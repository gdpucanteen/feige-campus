# R19 — DevOps / 构建配置审查报告

审查范围：docker-compose*.yml、docker/ 全部、k8s/ 全部、nginx 配置、server 各 pom.xml 与 application*.yml、apps 前端构建配置与 env 读取、根目录脚本、.github/workflows。
审查方式：只读逐文件审阅，所有结论均与代码实际读取的变量名/端口/路径交叉验证（含对 pnpm filter 行为、ES 镜像内置工具、mysqld-exporter 破坏性变更的实证核查）。
日期：2026-09-08

---

### BUG-1 [P0] admin 镜像 Dockerfile 与构建上下文不匹配，两条构建路径均必然失败
- 文件：`apps/admin/Dockerfile:6-14,28`；`docker-compose.yml:263-265`；`.github/workflows/cd.yml:88-89`、`cd-k8s.yml:71-72`
- 现有代码：
  ```dockerfile
  COPY pnpm-lock.yaml package.json pnpm-workspace.yaml ./
  COPY apps/admin/package.json apps/admin/
  COPY packages/shared-types/package.json packages/shared-types/
  ...
  COPY apps/admin/docker/nginx.conf /etc/nginx/conf.d/default.conf
  ```
  compose 声明 `context: ./apps/admin`，而 `pnpm-lock.yaml`/根 `package.json`/`pnpm-workspace.yaml` 只存在于仓库根目录 → `docker compose build admin` 直接报 `COPY failed`；`COPY apps/admin/docker/nginx.conf` 相对上下文也是错误路径（应为 `docker/nginx.conf`）。
  即使按 CI/CD 的方式用根目录上下文构建（`context: .`），Dockerfile 只拷贝了 `shared-types/i18n/ui` 三个 workspace 包的 package.json，而 `apps/admin/package.json:21-24` 依赖 `@feige/api-core`、`@feige/page-renderer-schema`（`workspace:*`），其 package.json 从未被 COPY → `pnpm install --frozen-lockfile` 无法解析 workspace 依赖，构建同样失败。
- 修复：统一改为根目录上下文（CI 已是如此），并补齐：
  ```dockerfile
  COPY packages/api-core/package.json packages/api-core/
  COPY packages/page-renderer-schema/package.json packages/page-renderer-schema/
  COPY apps/mini-program/package.json apps/mini-program/   # lockfile importer 完整性
  COPY apps/admin/docker/nginx.conf ... → 改为 COPY docker/nginx.conf（或统一上下文后保留原路径）
  ```
  同时将 `docker-compose.yml` 中 admin 的 `context: ./apps/admin` 改为 `context: .`（与 CI 一致）。

### BUG-2 [P0] 后端镜像 Dockerfile 拷贝的 jar 文件名与实际产物不符，后端镜像构建必然失败
- 文件：`server/Dockerfile:18`；`server/feige-web/pom.xml:117`
- 现有代码：
  ```dockerfile
  COPY --from=builder /build/feige-web/target/feige-web-*.jar app.jar
  ```
  ```xml
  <finalName>feige-campus</finalName>
  ```
- 问题：`finalName=feige-campus` 使 spring-boot repackage 产物为 `feige-web/target/feige-campus.jar`（另有 `feige-campus.jar.original`），目录中不存在任何 `feige-web-*.jar` → `COPY` 通配符匹配不到文件，`docker build ./server`（compose、ci.yml docker-build job、cd.yml/cd-k8s.yml 镜像构建）全部失败。
- 修复：Dockerfile 改为 `COPY --from=builder /build/feige-web/target/feige-campus.jar app.jar`，或删除 pom 的 `<finalName>` 保持默认 `feige-web-1.0.0.jar`。

### BUG-3 [P0] k8s NetworkPolicy 阻断 ingress-nginx 入站流量，外部流量全部被拒
- 文件：`k8s/base/network-policy.yaml:18-27,125-134`
- 现有代码：
  ```yaml
  ingress:
    - from:
        - podSelector: { matchLabels: { app: admin } }
        - podSelector: { matchLabels: { app: nginx } }   # 同命名空间、且集群中不存在该标签的负载
  ---
  default-deny-all: podSelector: {} / policyTypes: [Ingress, Egress]
  ```
- 问题：`default-deny-all` 选中 feige-prod 全部 Pod；backend/admin 的 Ingress 白名单只允许**同命名空间**内 `app=admin`/`app=nginx` 的 Pod，而流量实际来自 `ingress-nginx` 命名空间的控制器 Pod（标签为 `app.kubernetes.io/name=ingress-nginx`，且 k8s/ 目录中根本没有 `app=nginx` 的 Deployment）。策略生效后，经 Ingress 的所有外部 HTTP/HTTPS 流量被丢弃，站点完全不可访问。
- 修复：在 backend/admin 的 ingress 规则增加命名空间+标签选择器：
  ```yaml
  - from:
      - namespaceSelector: { matchLabels: { kubernetes.io/metadata.name: ingress-nginx } }
        podSelector: { matchLabels: { app.kubernetes.io/name: ingress-nginx } }
  ```

### BUG-4 [P0] k8s MySQL 从不创建 feige_app 用户，后端/备份任务必然连库失败
- 文件：`k8s/middleware/mysql-statefulset.yaml:25-32`；`k8s/base/backend-configmap.yaml:13`；`k8s/base/backup-cronjob.yaml:55-59`
- 现有代码：MySQL 容器 env 仅有 `MYSQL_ROOT_PASSWORD`、`MYSQL_DATABASE`，未挂载 `/docker-entrypoint-initdb.d`（compose 中的 `01_create_app_user.sh` 在 k8s 路径不存在）；而 ConfigMap 配置 `DB_USER: "feige_app"`，backend-secret 提供 `FEIGE_APP_PASSWORD`。
- 问题：K8s 部署的 MySQL 中不存在 `feige_app` 用户 → Spring Boot 数据源认证失败（Unknown user），Flyway 建表失败，备份 CronJob（同样以 feige_app 连接）失败。整个 k8s 后端无法工作。
- 修复：为 MySQL StatefulSet 增加 initdb 挂载（ConfigMap 存放 `CREATE USER 'feige_app'@'%'...; GRANT ... ON bbs_feige.* ...`，密码引用 `feige-app-password` Secret），或在 CD 中显式执行建用户 SQL。

### BUG-5 [P0] k8s Redis 启动命令误用命令替换 `$(REDIS_PASSWORD)`，密码错误 + 探针失败 + 无限重启
- 文件：`k8s/middleware/redis-statefulset.yaml:25-37,55-70`
- 现有代码：
  ```yaml
  command: ["sh", "-c", "- >- redis-server --appendonly yes --requirepass $(REDIS_PASSWORD) ..."]
  ```
- 问题：容器命令是 `sh -c`，`$(REDIS_PASSWORD)` 是**命令替换**（执行名为 REDIS_PASSWORD 的命令，报 not found 并替换为空串），不是变量展开 `$REDIS_PASSWORD`。结果：`--requirepass` 的值变成下一个 token（`--maxmemory`），实际密码既不是 Secret 值也未正确关闭；maxmemory 未设置。而 readiness/liveness 探针用 `redis-cli -a "$REDIS_PASSWORD"`（正确变量）认证 → NOAUTH → 探针永远失败 → Pod 反复重启，Redis 不可用。
- 修复：改为 `--requirepass "$REDIS_PASSWORD"`（保留 sh -c 外壳即可正确展开变量）。

### BUG-6 [P1] compose ES 健康检查使用 wget，elasticsearch 镜像内不存在该工具
- 文件：`docker-compose.yml:116`
- 现有代码：
  ```yaml
  test: ["CMD-SHELL", "wget -q -O- --no-check-certificate 'https://elastic:...@localhost:9200/_cluster/health' ..."]
  ```
- 问题：ES 官方 Dockerfile（v8.17.0，Debian 变体）仅安装 `curl`，不安装 `wget`（已核对 elastic/elasticsearch v8.17.0 的 distribution/docker Dockerfile：`apt install ... ca-certificates curl netcat ...`）。健康检查 shell 找不到 wget，退出码 127 → ES 容器永远 unhealthy（`--profile es` 启用时）。注：k8s 的 ES 探针用的是 curl，是正确的。
- 修复：改用 `curl -skf -u elastic:... https://localhost:9200/_cluster/health | grep -v '\"status\":\"red\"'`。

### BUG-7 [P1] mysqld-exporter v0.16.0 不支持 DATA_SOURCE_NAME，容器无法启动采集
- 文件：`docker/monitoring/docker-compose.yml:127-134`
- 现有代码：
  ```yaml
  image: prom/mysqld-exporter:v0.16.0
  environment:
    - DATA_SOURCE_NAME=feige_monitor:monitor_pass@(host.docker.internal:3306)/
  ```
- 问题：mysqld_exporter 自 v0.15.0 起移除了 `DATA_SOURCE_NAME` 环境变量（官方 release notes：改为必需 `--config.my-cnf`），v0.16.0 在缺少 my.cnf 时直接退出（"no configuration found"）→ 容器 CrashLoop，`mysql_up=0`，`MySQLDown` critical 告警永久触发。
- 修复：挂载 my.cnf 并改命令：
  ```yaml
  volumes: [./mysqld-exporter.my.cnf:/cfg/my.cnf:ro]
  command: ["--config.my-cnf=/cfg/my.cnf"]
  ```
  （my.cnf 内容 `[client] host=... user=feige_monitor password=...`）

### BUG-8 [P1] Promtail 的 compose 服务标签过滤值错误，永远采集不到任何日志
- 文件：`docker/monitoring/promtail-config.yml:20-22`
- 现有代码：
  ```yaml
  filters:
    - name: label
      values: ["com.docker.compose.service=feige-backend", "...=feige-admin", "...=feige-nginx"]
  ```
- 问题：`com.docker.compose.service` 标签的值是 **service 名**（compose 中定义为 `backend`、`admin`、`nginx`），不是 container_name（feige-backend 等只是 container_name）。过滤条件无匹配 → Loki 收不到任何容器日志 → 所有 Loki 类告警（ERROR 突增/StackTrace/OOM 等）与日志面板全部失效。下方 relabel 提取的同名标签也会得到 `backend` 而非 `feige-backend`。
- 修复：过滤值改为 `["backend","admin","nginx"]`。

### BUG-9 [P1] k8s Ingress snippet 引用不存在的 limit_req zone，导致 nginx 配置校验失败
- 文件：`k8s/base/ingress.yaml:14-26`（另 11 行 `proxy-buffers` 注解名无效）
- 现有代码：
  ```yaml
  nginx.ingress.kubernetes.io/configuration-snippet: |
    location ~ ^/v1/(auth|user)/login {
      limit_req zone=login_limit burst=5 nodelay;
    }
  ```
- 问题：`login_limit` zone 需在 nginx http 级别用 `limit_req_zone` 声明；ingress-nginx 控制器配置中并不存在该 zone（`limit-rps` 注解生成的是它自己的 zone）。snippet 注入后 `nginx -t` 报 `"login_limit" time zone "login_limit" is not found`，启用 snippet 注解校验的控制器会直接拒绝该 Ingress，否则控制器 reload 失败。另：`nginx.ingress.kubernetes.io/proxy-buffers` 不是有效注解名（应为 `proxy-buffers-number` + `proxy-buffer-size`），被静默忽略。
- 修复：删除该 location/limit_req 段（或通过控制器全局 ConfigMap 声明 zone）；注解改为 `proxy-buffers-number: "8"`。

### BUG-10 [P1] staging overlay 与 production 使用同一命名空间 feige-prod，staging 部署会覆盖生产
- 文件：`k8s/overlays/staging/kustomization.yaml:4`（对比 `overlays/production/kustomization.yaml:4`）
- 现有代码：staging overlay `namespace: feige-prod`。
- 问题：kustomize 的 namespace transformer 会把所有资源重写到 feige-prod。按 `verify-deploy.sh`/`cd-k8s.yml` 的用法执行 staging 部署（甚至默认参数即 staging）会直接替换生产集群中同名 Deployment/Service/Ingress/Secret，生产被灰度/测试版本覆盖。
- 修复：staging overlay 改 `namespace: feige-staging`，并确保该命名空间与中间件 DNS（backend-configmap 中写死 `*.feige-middleware.svc.cluster.local` 尚可共用）与 PDB/HPA 资源配套。

### BUG-11 [P1] canary Pod 被主 backend Service 选中，灰度版本直接承接全量生产流量
- 文件：`k8s/overlays/production/canary-deployment.yaml:16-18`（Pod 标签 `app: backend, track: canary`）；`k8s/base/backend-deployment.yaml:140-141`（Service `selector: app: backend`）
- 问题：主 Service 选择器只有 `app=backend`，canary Deployment 的 Pod 模板带有该标签 → canary Pod 同时注册进主 Service 的 Endpoints。灰度 Ingress 的 10% 权重形同虚设，canary 版本按 Pod 数量比例分走正式流量，且 HPA 缩容/滚动回滚语义混乱。
- 修复：主 Service 选择器增加 `track: stable`，主 Deployment Pod 模板补 `track: stable` 标签；canary 保留 `track: canary`。

### BUG-12 [P1] 蓝绿部署基于同一 compose 服务名实现，两套环境无法并存，切换窗口全站 502
- 文件：`scripts/blue-green-deploy.sh:113,145,265-269`；`docker-compose.blue.yml`；`docker-compose.green.yml`
- 问题：blue/green 覆盖文件只是修改同一 service（`backend`/`admin`）的 container_name/port。同一 compose project 中每个 service 只有一个容器，`up -d backend` 时配置变更触发 **recreate：先删除当前活跃容器（feige-backend-blue），再创建 feige-backend-green**。因此：
  1. 部署期间（健康检查最长 150s）Nginx 仍 upstream 到已被删除的 backend-blue → 生产 502；
  2. Step 5 健康检查失败时的"回滚"只是 `stop backend admin` → 此时活跃环境早已被删除，零实例在线，全站宕机；
  3. 结尾 nohup 清理 `stop backend admin` 同理只会误停新环境。
  蓝绿的核心前提（新旧两套同时在线）在该方案下根本不成立。
- 修复：使用两份独立 compose project（如 `-p feige-blue` / `-p feige-green` 各自的 compose 文件）或区分 service 名（backend-blue/backend-green 均为 base 内的独立 service），Nginx 在两者间切换。

### BUG-13 [P1] check-env-consistency.sh 必然失败：application.yml 引用 28 个未在 .env.example 定义的变量
- 文件：`scripts/check-env-consistency.sh:29-42`；`.env.example`；`.github/workflows/ci.yml:252-255`
- 实测复现（与脚本同逻辑比对）缺失清单（28 个）：`DB_HOST, DB_PASSWORD, DB_PORT, DB_USER, DB_USE_SSL, EDU_SYSTEM_CAPTCHA_FIELD, EDU_SYSTEM_COURSE_API_PATH, EDU_SYSTEM_PASSWORD_FIELD, EDU_SYSTEM_SESSION_TTL, EDU_SYSTEM_TIMEOUT, EDU_SYSTEM_USERNAME_FIELD, ES_HOST, ES_PORT, ES_SCHEME, ES_URIS, FLYWAY_ENABLED, HTTP_CONNECT_TIMEOUT, HTTP_READ_TIMEOUT, HTTP_SSL_INSECURE, LOG_LEVEL, RABBITMQ_HOST, RABBITMQ_PORT, REDIS_HOST, REDIS_PORT, SMS_ALIYUN_ENDPOINT, SMS_PROVIDER, SPRING_PROFILES_ACTIVE, TRUSTED_PROXY_PREFIXES`
- 问题：CI `config-check` job 第一步 `./scripts/check-env-consistency.sh`（`set -e` + `ERRORS>0 → exit 1`）恒为红色，阻断 PR 合并。
- 修复：脚本应跳过带默认值的引用（`${VAR:-default}`），或把这 28 个变量补入 .env.example；两者选其一使闭合检查真实通过。

### BUG-14 [P1] CI securityContext 硬性检查的排除清单与实际文件不符，config-check 第二处恒红
- 文件：`.github/workflows/ci.yml:267-271`
- 现有代码：
  ```bash
  grep -rL "securityContext" k8s/base/ --include="*.yaml" | grep -v "kustomization\|namespace\|network-policy\|resource-quota\|kube-linter" | grep -q . && exit 1
  ```
- 问题：k8s/base 下不含 "securityContext" 字符串的 yaml 还有 `backend-configmap.yaml`、`backend-hpa.yaml`、`backend-secret.yaml`、`ingress.yaml`（均不在排除正则中，也无此概念）→ `grep -q .` 命中 → 步骤恒 exit 1。该 job 在 BUG-13 修复后仍会失败。
- 修复：只对真正承载容器的文件（*-deployment.yaml、canary-deployment.yaml、backup-cronjob.yaml）检查，或显式排除 configmap/secret/ingress/hpa。

### BUG-15 [P1] e2e workflow 固定 pnpm@9 与 packageManager pnpm@10.0.0 冲突，E2E 永远失败于安装阶段
- 文件：`.github/workflows/e2e.yml:19-21`；`package.json:6`
- 现有代码：
  ```yaml
  - uses: pnpm/action-setup@v4
    with:
      version: 9
  ```
  ```json
  "packageManager": "pnpm@10.0.0"
  ```
- 问题：pnpm/action-setup 检测到 version 输入与 packageManager 字段不一致时直接报错 `Multiple versions of pnpm specified` → E2E job 无法启动。（Node 20 也低于 engines 要求的 >=22，仅 engines 默认不强制。）
- 修复：删除 `version: 9` 让 action 读 packageManager 字段，node 升到 22。

### BUG-16 [P1] 监控栈全部 host.docker.internal 采集目标在生产 compose 拓扑下不可达，critical 告警永久误报
- 文件：`docker/monitoring/prometheus.yml:19,66-127`；`docker-compose.yml`（backend/mysql/redis/rabbitmq 均仅 `expose` 无 `ports`）
- 现有代码：Prometheus 抓取 `host.docker.internal:8082`；blackbox-http/tcp 探测 `host.docker.internal:{8082,3306,6379,5672,9200}`；redis/mysql exporter 指向 `host.docker.internal:{6379,3306}`。
- 问题：按文档方式部署生产 `docker-compose.yml`（未叠加 dev overlay）时这些端口**均未发布到宿主机**，监控容器经 host.docker.internal 全部连不通：应用指标、RedisDown/MySQLDown、TcpPortUnreachable、BlackboxProbeFailed 等 critical 告警永久触发，监控体系失去意义。另外 prometheus.yml 的 `cadvisor:8080` 目标对应的服务已被注释删除，永为 down。
- 修复：监控栈加入 feige-net 网络并直接抓取服务名（`backend:8082`、`redis-exporter`→`redis:6379` 等），或在监控 compose 中按需叠加 dev overlay；删除 cadvisor 采集项。

### BUG-17 [P1] MySQL 监控用户弱口令 `monitor_pass` 硬编码入库且随首次初始化自动执行，权限过大
- 文件：`docker/mysql/init/07_mysql_monitor_user.sql:6-12`（git 已跟踪，位于自动执行的 `/docker-entrypoint-initdb.d`）
- 现有代码：
  ```sql
  CREATE USER IF NOT EXISTS 'feige_monitor'@'%' IDENTIFIED BY 'monitor_pass';
  GRANT PROCESS, REPLICATION CLIENT, SELECT ON *.* TO 'feige_monitor'@'%';
  ```
- 问题：任何新环境初始化都会创建 `'%'` 来源、字典弱口令、可 `SELECT` **全部库表数据**（含用户/支付数据）的账号，等同留了一个可从容器网络任意位置登录的只读后门。
- 修复：密码改为环境变量注入（`CREATE USER ... IDENTIFIED BY '${MYSQL_MONITOR_PASSWORD}'` 由 .sh 包装执行，compose 强制 `:?` 校验）；权限收敛为 `SELECT ON performance_schema.*` 等所需最小集；来源限 `%` → 具体网段。

### BUG-18 [P1] CD staging 部署后的健康检查探测未发布到宿主机的 8082 端口，部署成功也判失败
- 文件：`.github/workflows/cd.yml:120-125`；`docker-compose.yml:248-249`
- 现有代码：
  ```bash
  docker compose up -d --no-deps --build backend admin
  sleep 15
  curl -sf http://localhost:8082/actuator/health || exit 1
  ```
- 问题：docker-compose.yml（staging 服务器按 `git pull` 使用同一文件）中 backend 仅 `expose: 8082`，宿主机 curl 永远 connection refused → CD job 必失败（且 `up --no-deps --build` 还会踩中 BUG-2 的镜像构建失败）。另 `--no-deps` 跳过 depends_on，新容器可能在 MySQL 未就绪时启动。
- 修复：健康检查改为 `docker exec feige-backend curl -sf http://localhost:8082/actuator/health`，或使用 `--wait` 等待健康条件。

### BUG-19 [P2] Nginx 限流键取自可伪造的 X-Real-IP 头，暴力破解限流可被绕过
- 文件：`docker/nginx/nginx.conf:61-70`（blue-green conf 使用 $binary_remote_addr 无此问题）
- 现有代码：
  ```nginx
  map $http_x_real_ip $real_client_ip { default $http_x_real_ip; "" $remote_addr; }
  limit_req_zone $real_client_ip zone=login_limit:10m rate=5r/m;
  ```
- 问题：Nginx 本身就是边缘节点，`X-Real-IP` 是客户端可直接伪造的请求头。攻击者每次请求轮换 `X-Real-IP` 即可为 login_limit/api_limit 生成新桶，5 次/分钟的登录防爆破完全失效，并可用随机头撑爆所有限流共享内存。
- 修复：边缘 server 直接使用 `$binary_remote_addr`（若上层有可信 CDN/LB，应改用 `real_ip` 模块 + `real_ip_trusted_address` 白名单，而非无条件信任头）。

### BUG-20 [P2] .env.example 与实际代码读取严重脱节：8 组变量无任何代码消费，前端契约失真
- 文件：`.env.example:27-36,56-58,86-87,102-104,110-125,131-133`；`apps/mini-program/config/dev.ts,prod.ts`；`apps/admin/src/api/core.ts`；`server/feige-web/src/main/resources/application.yml`
- 实证（全库 grep，读取方为零）：
  - `WX_APPID_1/2、WX_SECRET_1/2`：服务端只读 `WECHAT_APP_ID/SECRET`（application.yml:215-216），多组密钥机制不存在；
  - `TARO_APP_API/TARO_APP_WX_APPID`：Taro 不读取 .env，值被硬编码在 `config/dev.ts`/`config/prod.ts` 的 defineConstants（`'"http://localhost:8082"'` / `'"https://api.feige-campus.com"'`），改 .env 不生效；`TARO_APP_WX_APPID` 无任何读取点；
  - `VITE_WX_APP_ID`：admin/mini-program 源码均无 `import.meta.env.VITE_WX_APP_ID`；
  - `FEISHU_APP_ID/FEISHU_APP_SECRET`、`SWAGGER_ENABLED`（实际只读 `SPRINGDOC_ENABLED`）、`ARCHIVE_ENABLED`（`docker/data-archive.yml` 未被任何 compose 挂载/`spring.config.import` 引用，也无代码读 `archive.*`）、`INTERNAL_API_TOKEN`（server 代码零引用，compose 也未传递；仅 k8s secret 里存在）；
  - `WORKER_ID` 仅在 `application-sharding.yml:217` 生效，而 compose 固定 `SPRING_PROFILES_ACTIVE: prod`（无 sharding），属无效注入。
- 后果：运维按模板配置这些变量会产生"已配置"的错觉（多组微信 appid、内部 API Token 认证等实际不存在），属安全配置幻觉。
- 修复：删除或实现上述变量；Taro 如需环境化应改为 `process.env.TARO_APP_API || '兜底'` 形式的 defineConstants 并接入 dotenv。

### BUG-21 [P2] 启用 ES 的文档化流程缺少必需变量 HTTP_SSL_INSECURE，启用后 TLS 握手必失败
- 文件：`docker-compose.yml:109-110,194`（ES `xpack.security.http.ssl.enabled=true`、`ES_URIS=https://elasticsearch:9200`）；`application.yml:247-249`（`http.ssl.insecure: ${HTTP_SSL_INSECURE:false}`）；`.env.example:71-76`（无该变量）
- 问题：ES 自启用 HTTPS 且证书为容器自签名；应用默认 `HTTP_SSL_INSECURE=false`。按 .env.example 注释的启用路径（`--profile es` + `ES_ENABLED=true`）打开 ES 后，客户端证书校验（PKIX）失败，搜索连接报错，且模板中找不到任何提示需要设置 `HTTP_SSL_INSECURE=true`（或配置 trustStore）。
- 修复：.env.example 增加 `HTTP_SSL_INSECURE=`（注明仅开发/自签场景，生产应配 trustStore）。

### BUG-22 [P2] create_es_user.json 中的 `${ES_APP_PASSWORD}` 不会被展开，应用账号密码为字面量字符串
- 文件：`docker/elasticsearch/create_es_user.json:5`
- 现有代码：
  ```json
  { "password": "${ES_APP_PASSWORD}", "roles": ["feige_app_role"], ... }
  ```
- 问题：文件头注释的用法是 `curl -d @create_es_user.json`，JSON 文件内容不经过 shell 展开，curl 原样提交 → ES 用户 `feige_app` 的密码被设为字面量 `${ES_APP_PASSWORD}`，且与 .env 中任何值都不一致，后续连接必然 401。
- 修复：改用 `envsubst < create_es_user.json | curl -d @- ...`，或用 `-u` + `--data-binary` 从 shell 变量拼 JSON。

### BUG-23 [P2] verify-deploy.sh 每次运行都会用 CHANGE_ME 占位 Secret 覆盖线上真实密钥
- 文件：`k8s/verify-deploy.sh:33-36`
- 现有代码：
  ```bash
  kubectl apply -f k8s/base/backend-configmap.yaml -n "$NAMESPACE"
  kubectl apply -f k8s/base/backend-secret.yaml -n "$NAMESPACE"
  ```
- 问题：backend-secret.yaml 内容为 `CHANGE_ME_IN_PRODUCTION` 占位符。生产上用 `kubectl create secret`（文件注释推荐的方式3）设置的真实密钥会在下次跑"部署验证"时被服务端 apply 覆盖回占位值，随后的滚动更新即全体认证失败。
- 修复：脚本中删除 Secret 的 apply（只提示人工确认），或改为 `--dry-run` 检查存在性。

### BUG-24 [P2] MySQL 慢查询日志挂载目录权限不对，#107 声称的慢日志持久化实际不生效
- 文件：`docker-compose.yml:37,46-48`（`./logs/mysql:/var/log/mysql` + `--slow-query-log-file=/var/log/mysql/slow.log`）
- 问题：宿主机 `./logs/mysql` 不存在时由 Docker 以 root:root 自动创建；mysqld 以 mysql 用户运行且入口脚本只 chown 数据目录，不 chown 该挂载 → 无法创建 slow.log，MySQL 启动时输出 "Could not use ... turning logging off" 后禁用慢日志继续运行（不致命，但慢查询监控静默失效）。
- 修复：部署前 `install -d -o 999 -g 999 ./logs/mysql`（或改为挂载到 /tmp 等可写路径并调整 slow-query-log-file）。

### BUG-25 [P2] monitoring/.env 模板 REDIS_PASSWORD 为空（exporter 认证必败），并预置弱 Grafana 口令
- 文件：`docker/monitoring/.env:1-2`
- 现有代码：
  ```
  GRAFANA_ADMIN_PASSWORD=feige_admin_2026
  REDIS_PASSWORD=
  ```
- 问题：主栈强制 Redis 密码（`--requirepass`），redis-exporter 拿空密码访问必 NOAUTH → `redis_up=0` → `RedisDown` critical 永久误报；`feige_admin_2026` 为可猜测的弱口令（该文件被 .gitignore 忽略未入库，但作为交付模板随目录分发，被直接沿用概率高）。
- 修复：REDIS_PASSWORD 引用根 .env（`env_file` 或部署脚本导出）；Grafana 密码置空强制要求填写，或至少给出强口令生成提示。

---

## 已覆盖文件清单

**根目录**
- docker-compose.yml / docker-compose.dev.yml / docker-compose.blue.yml / docker-compose.green.yml / docker-compose.blue-green-base.yml
- .env.example / .env.development / .env.production（均未入 git，已核对）/ .dockerignore / .gitignore（相关条目）
- package.json / pnpm-workspace.yaml / turbo.json / sonar-project.properties / .mvn-settings-local.xml
- i18n-check.cjs / .husky/pre-commit
- scripts/：blue-green-deploy.sh、blue-green-rollback.sh、check-env-consistency.sh、generate-ssl-cert.sh、security-gate.sh（其余 *.cjs/*.py 为本地开发/覆盖率辅助脚本，未接入构建/CI，逐一定位过用途）
- .github/workflows/：ci.yml、cd.yml、cd-k8s.yml、e2e.yml、zap-scan.yml

**docker/**
- server 侧无；docker/backup.sh、docker/data-archive.yml
- docker/nginx/nginx.conf、nginx-blue-green.conf、ssl/.gitignore、ssl/README.md
- docker/mysql/init/01_create_app_user.sh、02~06 迁移 SQL（头部与幂等性核对）、07_mysql_monitor_user.sql
- docker/elasticsearch/create_es_role.json、create_es_user.json
- docker/monitoring/：docker-compose.yml、.env、prometheus.yml、promtail-config.yml、blackbox.yml、README.md、rules/alerts.yml、grafana/provisioning/{datasources,alerting,dashboards}/*、grafana/dashboards/*.json（数据源 uid 与 provisioning 一致性核对）

**k8s/**
- base/：namespace、backend-configmap、backend-secret、backend-deployment、backend-hpa、admin-deployment、ingress、backup-cronjob、network-policy、resource-quota、kustomization
- overlays/production/：kustomization、replica-patch、canary-deployment；overlays/staging/：kustomization、replica-patch
- middleware/：mysql、redis、rabbitmq、elasticsearch StatefulSet 各文件；kube-linter.yaml；verify-deploy.sh

**server/**
- Dockerfile、pom.xml（root）、feige-common/pom.xml、feige-service/pom.xml、feige-web/pom.xml
- feige-web/src/main/resources/application.yml（全部 env 引用与 compose/k8s 逐项对照）、application-sharding.yml（WORKER_ID 读取点）、application-test.yml（测试 profile）

**apps/**
- admin：Dockerfile、docker/nginx.conf、package.json、vite.config.ts、index.html、playwright.config.ts、.env.example、.env.production、src/api/core.ts 与 src/main.ts 的 env 读取点
- mini-program：package.json、config/index.ts、config/dev.ts、config/prod.ts、project.config.json（appid）、src/services/api/core.ts 的 TARO_APP_API 读取点

**审查中排除的候选（验证后非 bug，避免误报）**
- CI `pnpm --filter admin/mini-program`：实测 pnpm v10 能匹配 `@feige/*` 包名，非 bug；
- k8s ES 探针用 curl：ES 镜像含 curl（仅缺 wget），非 bug；compose 的 wget 为 bug（BUG-6）；
- readiness/liveness `/actuator/health/{readiness,liveness}`：Spring Boot 检测到 K8s 环境自动启用探针端点，非 bug；
- CSP `nonce-$request_id`：Vite 产物 index.html 无内联脚本，`'self'` 覆盖外部脚本，非功能缺陷；
- sonar-project.properties 中 `${SONAR_ORGANIZATION}` 字面量：CI 以 `-Dsonar.organization` 覆盖，非阻断。
