# k8s-v2 —— 肥哥校园 V2 Kubernetes 清单

对应主执行文档附录 B **Task 13** 的发布平台部分。只承载 **V2 一套运行环境**：
`Deployment/feige-v2-backend` 的镜像来自 `server-v2/feige-bootstrap` 构建产物
（`docker-v2/backend/Dockerfile`），数据库是独立库 `feige_campus_v2`。

## 0. 这套清单明确不做的事

* 不做蓝绿、灰度、影子流量、按比例分流 —— 清单里没有任何分流权重/多版本 Service/双 upstream。
* 不做"切回另一套运行环境" —— 失败处置只有一条路：关闭 V2 写入口 + 按**经账本校验的 V2 快照**恢复。
* 不部署中间件（见第 5 节），也不部署 V1 遗留的任何对象。

## 1. 目录

```
k8s-v2/
├── base/
│   ├── kustomization.yaml
│   ├── namespace.yaml               # 对象名被 overlay 的 namespace: 自动改写
│   ├── serviceaccount.yaml          # automountServiceAccountToken: false
│   ├── backend-configmap.yaml       # 非敏感配置 + feige-v2-write-gate（停写闸门）
│   ├── backend-secret.example.yaml  # 凭据 key 清单模板（不列入 resources，勿 apply）
│   ├── backend-deployment.yaml      # 3 副本 + 三探针 + 跨 AZ 分布 + 只读根文件系统
│   ├── backend-service.yaml         # feige-v2-backend / feige-v2-backend-metrics(headless)
│   ├── backend-hpa.yaml
│   ├── backend-pdb.yaml
│   ├── ingress.yaml                 # 只暴露 /api/v2（含实时通道 /api/v2/ws）
│   ├── network-policy.yaml          # 默认拒绝入站 + 出站白名单
│   └── service-monitor.yaml         # ServiceMonitor + PrometheusRule（切换门禁告警）
└── overlays/
    ├── staging/                     # 2 副本 / PDB=1 / rc 镜像 / staging 域名 / debug 日志
    └── production/                  # 4 副本 / PDB=3 / 签发镜像 / 生产域名 / 跨 AZ 硬约束
```

| 差异项 | staging | production |
|---|---|---|
| namespace | `feige-v2-staging` | `feige-v2-prod` |
| 副本 / HPA | 2 / 2~4 | 4 / 4~12 |
| PDB minAvailable | 1 | 3 |
| 资源 request/limit | 768Mi·300m / 1536Mi·1500m | 1536Mi·1 / 2Gi·2 |
| 镜像 tag | `v2.0.0-rc` | `v2.0.0` |
| 域名 | `v2-api.staging.feige-campus.internal` | `v2-api.feige-campus.com` |
| 跨 AZ | ScheduleAnyway（单 AZ 可跑） | **DoNotSchedule**（不可满意则不调度） |
| ES / 文档端点 / 日志 | ES on、Springdoc on、debug | ES on、Springdoc off、info |

## 2. 渲染与部署

```bash
kubectl kustomize k8s-v2/overlays/staging      # 离线渲染，不需要集群
kubectl kustomize k8s-v2/overlays/production
kubectl apply -k k8s-v2/overlays/staging       # apply 前必须已存在 feige-v2-backend-secret
```

## 3. 凭据注入（不允许出现在清单里）

`base/backend-secret.example.yaml` 只声明 key 清单，值全是 `REPLACE_ME_FROM_KMS:*` 占位符，
并且**没有列进 `resources`** —— 列进去的话 `kubectl apply -k` 会用占位符覆盖线上凭据。
生产用 ExternalSecret/SealedSecret 由 KMS 渲染出同名 Secret `feige-v2-backend-secret`，
key 集合必须与该模板一致（`scripts/v2/verify-deploy.ps1` 会比对模板 key 与部署脚本清单）。

轮换：`JWT_ACCESS_SECRET`、`JWT_REFRESH_SECRET`、`PHONE_HMAC_SECRET`、
`SCHOOL_ENCRYPT_AES_KEY` 需具备双版本并存窗口，轮换 SOP 见
`docs/operations/RELEASE-AND-ROLLBACK.md`；`restore-drill.ps1` 会校验轮换后 HMAC 索引仍可定位。
（`RSA_PRIVATE_KEY` 不在清单里：V2 无任何消费方，2026-10-13 已随 X-14 清理删除。）

## 4. 探针端点约定（三个，语义互不替代）

| 端点 | 谁在用 | 语义 | 失败后果 |
|---|---|---|---|
| `/actuator/health/liveness` | kubelet livenessProbe | **只看进程自身**（死锁、线程池卡死），不含外部依赖 | 重启容器 |
| `/actuator/health/readiness` | kubelet readinessProbe | 该副本可服务：DB/Redis/MQ 连通（分组里就这三项 + `readinessState`，见 `application.yml` 的 `group.readiness.include`）。**不含"迁移已到 head"**——那是 `GET /api/v2/health/migrations` 单独回答的问题，Boot 没有 Flyway 健康指示器，别把两件事混成一个探针 | 摘出 Service Endpoints，不重启 |
| `/api/v2/health/ready` | `scripts/v2/blue-green-deploy.ps1` 第 5 步开写门禁 + ingress 独立 path | 转译 Boot 的 `readiness` 分组（`readinessState/db/redis/rabbit`）+ 如实下发当前写闸门状态。**不含迁移版本、outbox 心跳、账本自检**：迁移由下一条单独判，后两者至今没有任何实现（OBSERVABILITY.md 第 7 节的 `feige_v2_outbox_*`/`feige_v2_ledger_imbalance_total` 全部标为待补/待实现） | 不开写；已开写则触发关写入口评估 |
| `/api/v2/health/migrations` | 同上脚本第 4 步 | 迁移是否已到 head（`currentVersion` 按 `installed_rank` 取）、有无失败记录；读不到可信事实一律 503 + 原因码 | 不开写（exit 14） |

liveness 不含外部依赖是刻意的：MySQL 抖动时如果 liveness 也失败，滚动会把全部副本重启掉，
把一次依赖抖动放大成全站不可用。

### 4.1 边缘（ingress）请求体上限与流式响应

`base/ingress.yaml` 的 `proxy-body-size: 20m` 与 `docker-v2` 的 200m **不是同一条判据**，别当成漏配：

* docker-v2 的 200m 只放行一条路径 `/api/v2/media/{id}/bytes`（H5 同源回环代理上传）；
* k8s 侧没有 H5 静态站点/同源回环管线（见 `docker-v2/nginx/conf.d/mini-h5.conf` 头注释的缺口登记），
  媒体字节走 OSS/S3 预签名直传、不经过 ingress。因此 20m 实际覆盖 JSON/小图与认证材料
  evidence-bytes（应用层上限同为 20MB），与业务上限一致；
* **待办（登记，不阻塞切换）**：若将来把 H5 同源代理上传搬进 k8s，ingress-nginx 的
  `proxy-body-size` 是 Ingress 级注解、不能按 path 设——届时需拆一个只含 `/api/v2/media`
  路径的独立 Ingress 并单独注解 200m，或让上传继续直连 OSS。未做这项之前，k8s 下
  >20MB 的同源媒体字节上传预计 413（当前拓扑没有这条路径，故不构成阻断）。

`proxy-buffering: "off"` 是 2026-10-18 审计补的：管理端审核推送 SSE
（`/api/v2/admin/review-notifications/stream`）与 AI 流式
（`POST /api/v2/ai/conversations/{id}/messages`）在 nginx 默认缓冲下会被攒包。注解是
Ingress 级（不能按 path 设），因此对全部 `/api/v2` 响应生效；与已有的 3600s
`proxy-read-timeout`/`proxy-send-timeout` 同一取舍。

## 5. 中间件接线（本目录不含中间件清单）

k8s-v2 只部署无状态应用。`backend-configmap.yaml` 里写死了三组服务名，
它们是 V2 侧的**契约**，中间件（托管实例或 Operator）安装时必须满足，或改这里：

| 用途 | 期望 DNS 名 | 生产 HA 要求 |
|---|---|---|
| MySQL | `mysql-primary.feige-v2-middleware.svc.cluster.local:3306` | 托管主从 / Group Replication，跨 AZ，binlog ROW+GTID，跨区备份 |
| Redis | `redis-master.feige-v2-middleware.svc...:6379` | Sentinel/Cluster；V2 语义下所有 key 可重建 |
| RabbitMQ | `rabbitmq.feige-v2-middleware.svc...:5672` | **≥3 节点 quorum 集群（RF=3）**，队列定义同 `docker-v2/rabbitmq/definitions.json` |
| Elasticsearch | `elasticsearch-master.feige-v2-middleware.svc...:9200` | 多节点 + 副本分片；索引可全量重建 |

中间件命名空间必须带 `feige.v2/tier: middleware` 标签，否则 `network-policy.yaml` 的
出站白名单会把它挡掉（3306/6379/5672/9200）。

**当前清单没有证明任何数据层 HA**：`docker-v2/` 是单副本 staging 形态，k8s-v2 则完全不含数据层。
生产切换前必须出具中间件拓扑证据，否则 `docs/architecture-v2/RPO-RTO.md` 的目标不成立。

数据层生产 HA 的**现状、待决事项、验收命令与 owner** 统一登记在
[RPO-RTO.md 第 3.1 节](../docs/architecture-v2/RPO-RTO.md)
（2026-10-20 审计 R-03，P0）。本仓库当前**没有任何** MySQL/Redis/RabbitMQ/ES 生产 HA 证据，
在 RPO-RTO §3.1 的验收项全部附上原始命令输出之前，不得在任何发布说明里写"数据层 HA 已就绪"。
`k8s-v2` 的 `network-policy.yaml` 只证明"若中间件存在，出站白名单会放行 3306/6379/5672/9200"，
不证明中间件本身存在或多副本。

边缘 XFF 信任链另见 `base/backend-configmap.yaml` 第 33–42 行与 `base/ingress.yaml` 注解注释：
V2 **不读** `TRUSTED_PROXY_PREFIXES`（2026-10-20 R-07 已把 overlay 残留注入删除），
XFF 采信由 `server.forward-headers-strategy=native` + `server.tomcat.remoteip.internal-proxies` 承担。

## 6. 停写 / 开写在 k8s 形态下怎么做

```bash
# 停写（读路径不受影响）
kubectl -n feige-v2-prod patch configmap feige-v2-write-gate \
  --type merge -p '{"data":{"enabled":"false"}}'
# kubelet 会在 ~1 分钟内把 /etc/feige/v2/gate/enabled 同步为 false，
# 应用侧随后对 POST/PUT/PATCH/DELETE 返回 503 + {"code":10007,"errorCode":"WRITE_FROZEN"}
kubectl -n feige-v2-prod exec deploy/feige-v2-backend -- cat /etc/feige/v2/gate/enabled

# 开写
kubectl -n feige-v2-prod patch configmap feige-v2-write-gate \
  --type merge -p '{"data":{"enabled":"true"}}'
```

必须如实记录的边界：

1. **闸门文件的热生效有 ~1 分钟同步延迟**（kubelet 同步 ConfigMap 卷），切换脚本在停写后要确认
   判据真的变了才算生效。确认有两条独立的读法，都要用：
   * `POST /api/v2/__cutover_write_probe` —— 503 才是已冻结，404/405 是已开放。
     探测**必须带 `X-Client-Version`**：交付层把版本下限排在停写之前求值，
     缺这个头会先拿到 426，于是"已冻结"会被读成"未冻结"（`blue-green-deploy.ps1` 已按此实现，
     线上抬高 `MIN_CLIENT_VERSION` 时用 `-MinimumClientVersion` 传进去）。
   * `GET /api/v2/health/ready` 的 `writeFrozen` 字段 —— 与闸门过滤器读同一个 `WriteGate` 实例，
     用于交叉核对，不能单独作为结论（它只说应用"自认为"是什么状态）。
2. ingress-nginx **不支持按 HTTP 方法路由**，所以 k8s 形态不能用"只挡写请求"的 ingress 规则实现闸门；
   应用侧闸门是唯一正确实现。
3. 停写判据是 **启动配置与闸门文件的并集**：`V2_WRITE_FROZEN=true` 是下限，
   闸门文件写 `true` 也压不回去（防止 ETL 未完时被放开）。文件侧 fail-closed：
   配了路径却读不到/内容不认识一律按停写，与 docker 形态 nginx「缺 `write-enabled` 文件即 503」同一条规则。
4. 在闸门链路异常需要紧急冻结时，可用
   `kubectl -n feige-v2-prod scale deploy/feige-v2-backend --replicas=0` 级别的粗颗粒手段，
   但它**连读路径一起停**，只允许在"资金事实异常"时按主执行文档第 3.2 节使用。

## 7. 校验记录（真实执行，2026-09-18）

```
$ kubectl kustomize k8s-v2/overlays/staging
EXIT=0    # 渲染 14 个对象；Namespace=feige-v2-staging、replicas=2、PDB minAvailable=1、
          # image=ghcr.io/feige/feige-campus-v2-backend:v2.0.0-rc、host=v2-api.staging.feige-campus.internal

$ kubectl kustomize k8s-v2/overlays/production
EXIT=0    # replicas=4、PDB minAvailable=3、HPA 4~12、image tag=v2.0.0、host=v2-api.feige-campus.com
```

本机 `kubectl` 只有客户端（无集群连接），因此**未做** `apply --dry-run=server`、
未验证 ServiceMonitor/PrometheusRule CRD 是否存在、未验证 PSS 是否真的放行这些 Pod。
`NetworkPolicy` 与 `ServiceMonitor` 的实际生效性必须在 staging 集群首次部署时补证（Task 15）。

## 8. RabbitMQ quorum 队列参数变更（维护窗口）

队列名来源 `EventKind.queueName()`：`feige.v2.{money,trade,notify,search,cache,stats,ai,job}.queue`。
V2 全部为 quorum queue，`money/trade/job` 额外 `x-single-active-consumer=true`，**不设 TTL**。
参数不可原地变更，窗口步骤（删队列 → 重建 → 重放未消费事件）统一记录在
`docker-v2/README.md` 第 6 节；k8s 形态把其中的 `docker compose exec rabbitmq` 换成
`kubectl exec sts/rabbitmq-N -- rabbitmqctl ...`，其余顺序与判据一致。

## 9. 需要 Java 侧补齐的项（阻塞本清单真正可用）

| 需要 | 用途 | 状态与缺失时的表现 |
|---|---|---|
| `GET /api/v2/health/ready` | 开写门禁（第 4、6 节） | ✅ 已实现（`V2ReadinessController`，转发 Boot 的 readiness 分组）。缺失时曾表现为切换脚本第 5 步恒 404 |
| 读 `FEIGE_V2_WRITE_GATE_FILE` 并拒绝写方法（10007） | k8s 形态停写 | ✅ 已实现（`WriteGate`，每请求重读挂载文件）。缺失时曾表现为 patch ConfigMap 静默无效 |
| 迁移版本与 head 校验（原设计路径 `/api/v2/admin/migrations/status`） | 开写门禁第 4 步 | ✅ 已实现，但**刻意不在原路径**：`/api/v2/admin/**` 要鉴权，而发布脚本发的是匿名 GET ⇒ 实现出来必然 401。落在 `GET /api/v2/health/migrations`（`V2ReadinessController`），事实来源是 actuator 的 `FlywayEndpoint`，按 `installed_rank` 取 head；`FEIGE_V2_MIGRATION_PROBE_PATH` 已同步。拿不到可信事实（端点缺席 / 无 Flyway bean / 历史表读不出 / 多库歧义 / 只有失败记录）一律 503 并带原因码 |
| actuator 暴露 `health/liveness`、`health/readiness`、`prometheus` | 三探针 + 指标 | ✅ 已在 `application.yml`；**并且 readiness 分组现在显式含 `db,redis,rabbit`** —— 只开 `probes.enabled` 而不在 `group.readiness.include` 里列依赖探针时，MySQL 全挂也报 UP |
| `feige_v2_*` 指标（OBSERVABILITY.md 第 3 节） | 告警与观察窗口判据 | 🟡 部分已注册：`v2-alerts.yml` 引用 14 个指标名，Java 侧注册命中契约 **3 条**（`http_requests_total`、`rate_limit_rejected_total`、`write_frozen`；2026-09-21 由 `scripts/v2/check-metrics-contract.mjs` 实测，分母同属该脚本输出）。被告警引用但仍未注册 **13 条**，已逐名带归属登记在 OBSERVABILITY.md 第 7 节，其中 2 条（`outbox_oldest_pending_seconds`、`ws_delivery_p99_seconds`）标注为**本仓当前没有可打点的位置**，不是"忘打点"。缺它时规则无数据，`absent()` 类告警会把"没有指标"报成"链路停摆" |

> 前四行以前只是"表格里写着待补"，没有任何东西会因此变红 —— 这正是它能长期存在的原因。
> 现在 `scripts/v2/verify-deploy.ps1` 第 6 节会跨产物核对：清单引用的每个切换判据端点，
> 必须既有 Java 映射、又在免鉴权公开集里，否则门禁直接把切换挡住。
> 最后一行是同一个形状的第三个引用面（规则 ↔ 注册），它不归 `verify-deploy` 管，
> 归 `scripts/v2/check-metrics-contract.mjs`：名字对不上、类型对不上、接线被拆、缺口没登记，都直接红。
