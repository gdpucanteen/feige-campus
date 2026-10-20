# R-13 运行时实测证据（2026-10-20，本机 Docker）

> **边界**：本目录是本机 Docker Desktop 上的**运行时验证**，不是 staging / 生产证据。
> 数据库是本次新建的隔离 MySQL 容器（验证后连同匿名卷删除），**没有触碰**现网 `feige-v2-mysql`
> （其 schema 仍是旧 V76）。应用进程用本地构建的 jar + `feige-campus-v2-backend:local` 镜像的 JRE 启动，
> 未跑 `mvn`、未改仓库源码。
>
> 目标（R-13）：① Admin 白名单空表 → 拒绝启动；② 播种后 → 启动成功；③ 回调应用层 IP 白名单：
> 未配置 → 403、配置但不命中 → 403、命中 → 非 403。

## 1. 被测件与环境

| 项 | 值 |
|---|---|
| jar | `server-v2/feige-bootstrap/target/feige-campus-v2.jar`（6,296,9218 B，mtime 2026-10-20 07:06:34）|
| jar sha256 | `92CE86EC23E39D1245CA2F100F4E7273085084693A56F2A1F46D06A930FFF73B` |
| JRE 镜像 | `feige-campus-v2-backend:local` @ `sha256:d4c6dd99e9bf…`，Temurin 21.0.12.1，内含 curl |
| 隔离 MySQL | `mysql:8.4` @ `sha256:0744ee5ef89c…`，容器名 `r13-runtime-mysql`，网络 `feige-v2-net` |
| DB | `feige_campus_v2`（新建），账号 `feige_v2_app`；Flyway 从空库迁移到 **V95** |
| 运行 | `docker run --network feige-v2-net --entrypoint java -v <jar>:/app/app.jar:ro … -jar /app/app.jar` |
| 启动类含 R-13 | jar 内 `BOOT-INF/classes/com/feige/v2/bootstrap/security/AdminIpWhitelistStartupCheck.class` 存在；web 过滤器在 `BOOT-INF/lib/feige-web-2.0.0.jar` 内 |

**隔离取舍（如实记录）**：
- Redis / Rabbit 连接参数取自 `docker-v2/.env` 并经环境变量注入，但 `EVENTS_TRANSPORT=memory`——
  避免测试实例消费/抢占 staging RabbitMQ 队列里的真实事件（本验证只需应用启动面，不需要事件链路）。
- 认证/加密密钥同样取自 `docker-v2/.env`（生产 profile 启动必需），日志与证据中不落密钥值。
- 所有容器未发布宿主端口（仅 `feige-v2-net` 内互访），callback 请求从应用容器内部对 `127.0.0.1:8082` 发起，
  因此应用侧 `getRemoteAddr()` 恒为 `127.0.0.1`（过滤器日志逐条打印 ip 可证）。

## 2. 命令模板（密钥以占位符表示）

```text
# 隔离 MySQL
docker run -d --name r13-runtime-mysql --network feige-v2-net \
  -e MYSQL_ROOT_PASSWORD=<test-only> -e MYSQL_DATABASE=feige_campus_v2 \
  -e MYSQL_USER=feige_v2_app -e MYSQL_PASSWORD=<test-only> -e TZ=Asia/Shanghai mysql:8.4

# Test A：prod profile + 空表 + 强校验开 → 应拒绝启动
docker run -d --name r13-runtime-app-a --network feige-v2-net --entrypoint java \
  -v <repo>/server-v2/feige-bootstrap/target/feige-campus-v2.jar:/app/app.jar:ro \
  -e SPRING_PROFILES_ACTIVE=prod -e SERVER_PORT=8082 \
  -e SPRING_DATASOURCE_URL='jdbc:mysql://r13-runtime-mysql:3306/feige_campus_v2?useSSL=true&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai&rewriteBatchedStatements=true' \
  -e SPRING_DATASOURCE_USERNAME=feige_v2_app -e SPRING_DATASOURCE_PASSWORD=<test-only> \
  -e SPRING_DATA_REDIS_HOST=redis -e SPRING_DATA_REDIS_PORT=6379 -e SPRING_DATA_REDIS_PASSWORD=$REDIS_PASSWORD \
  -e SPRING_RABBITMQ_HOST=rabbitmq -e SPRING_RABBITMQ_PORT=5672 \
  -e SPRING_RABBITMQ_USERNAME=$RABBITMQ_USER -e SPRING_RABBITMQ_PASSWORD=$RABBITMQ_PASSWORD \
  -e EVENTS_TRANSPORT=memory -e ES_ENABLED=false -e V2_CACHE_ENABLED=false \
  -e JWT_ACCESS_SECRET=$JWT_ACCESS_SECRET -e JWT_REFRESH_SECRET=$JWT_REFRESH_SECRET \
  -e PHONE_HMAC_SECRET=$PHONE_HMAC_SECRET -e SCHOOL_ENCRYPT_AES_KEY=$SCHOOL_ENCRYPT_AES_KEY \
  -e FEIGE_V2_ADMIN_IP_WHITELIST_REQUIRED=true -e WORKER_ID=r13-a -e TZ=Asia/Shanghai \
  feige-campus-v2-backend:local -jar /app/app.jar

# Test B：播种（合法 UUIDv7 id）后，dev profile + 同一强校验 → 应启动成功
docker exec -e MYSQL_PWD=<test-only> r13-runtime-mysql mysql -ufeige_v2_app -N -B \
  --execute="INSERT INTO admin_ip_whitelist (id, cidr, note) VALUES (UNHEX(REPLACE('<uuidv7>','-','')),'127.0.0.1/32','runtime-test')" \
  feige_campus_v2

# Test C：三个实例（空 / 命中 / 不命中）分别 curl
docker exec r13-runtime-app-<x> curl -s -o /dev/null -w '%{http_code}' -X POST \
  http://127.0.0.1:8082/api/v2/callbacks/wechat/pay \
  -H 'Content-Type: application/json' -H 'X-Client-Version: 2.0.0' -d '{}'
```

## 3. 结论（三条，全部 PASS）

### 结论 A：Admin 白名单空表 → 拒绝启动 ✅

- 场景：全新隔离库（Flyway 已迁移到 V95，`admin_ip_whitelist` 空表）+ `SPRING_PROFILES_ACTIVE=prod`
  + `FEIGE_V2_ADMIN_IP_WHITELIST_REQUIRED=true`。
- 结果：容器 **exit code = 1**；启动失败于 bean `adminIpWhitelistStartupCheck`，日志原文：
  > 管理后台 IP 白名单强校验已开启（feige.v2.admin.require-configured=true 或 FEIGE_V2_ADMIN_IP_WHITELIST_REQUIRED=true），但 admin_ip_whitelist 表为空：空表 = 管理端入口对全网开放，按 fail-closed 拒绝启动。修复方式（任选其一）：…
- 附加判据：日志中**没有**出现 `生产能力矩阵校验失败` —— 失败点确实是 R-13 启动校验，而不是 prod 能力矩阵；
  端口未监听、Tomcat 未启动。
- 证据：`test-a-prod-empty-whitelist.log`（249 行，含 Flyway V1→V95 与上述异常栈）。

### 结论 B：播种白名单后 → 启动成功 ✅

- 场景：向隔离库写入 1 条 `('127.0.0.1/32','runtime-test', id=合法 UUIDv7)`，同一 `required=true` 启动。
- 结果：容器启动成功；日志 `管理后台 IP 白名单强校验通过：生效条目 1 条` →
  `Tomcat started on port 8082` → `Started FeigeV2Application in 8.317 seconds`；
  `GET /actuator/health/liveness` 返回 **HTTP 200 `{"status":"UP"}`**。
- 证据：`test-b-startup-success.log`、`test-b-seed-whitelist-valid-uuidv7.log`、`db-state-final.log`
  （whitelist 1 行、flyway 最新 V95 success=1）。
- 说明（profile 取舍）：prod profile 在通过本校验后还会执行生产能力矩阵（要求真实 OSS/短信/推送/支付等
  外部能力），本机没有这些外部能力，prod 全量启动无法在本环境诚实通过；因此 Test B 用
  `SPRING_PROFILES_ACTIVE=dev` + **显式** `FEIGE_V2_ADMIN_IP_WHITELIST_REQUIRED=true` 隔离验证
  "校验通过则启动成功"这一段。校验本身由配置开关驱动、与 profile 无关（A 已用 prod 证明开关生效）。

### 结论 C：回调应用层 IP 白名单 fail-closed + 命中/不命中区分 ✅

| 场景 | `PAYMENT_CALLBACK_IPS` | 请求来源 | 结果 |
|---|---|---|---|
| C1 未配置 | 空 | 127.0.0.1 | **HTTP 403**，`ACCESS_DENIED`，message=“支付回调来源 IP 白名单未配置（feige.v2.payment.callback-ips），回调入口已默认关闭” |
| C2 命中 | `127.0.0.1/32` | 127.0.0.1 | **HTTP 503**（非 403），`CAPABILITY_NOT_CONFIGURED` —— 已越过白名单过滤器，进入回调处理器后因 `WECHAT_PAY_ENABLED=false` 验签能力未配置而 fail-closed |
| C3 配置但不命中 | `10.0.0.0/8` | 127.0.0.1 | **HTTP 403**，`ACCESS_DENIED`，message=“支付回调来源 IP 不在白名单” |

- 过滤器日志逐条带来源 IP，可证明判定基于 `getRemoteAddr()`：
  `c.f.v.w.s.CallbackIpAllowlistFilter - 回调来源不在应用层 IP 白名单: ip=127.0.0.1 path=/api/v2/callbacks/wechat/pay`。
- C2 的 503 是预期的"非 403"：R-13 要求的是白名单命中后不再被 403 拦截，报文进入业务链路由验签/能力闸
  继续把关（本环境支付未开启，故 503 CAPABILITY_NOT_CONFIGURED，仍不产生资金事实）。
- 证据：`test-c1-empty-allowlist-response.json`、`test-c2-allowed-response.json`、
  `test-c3-not-matching-response.json`、`test-c-results-summary.txt`、对应 `test-c*.log`。

## 4. 运行时额外发现（未改源码，登记待后续修复）

1. **启动失败文案里的示例 SQL 不可执行（缺陷）**：错误信息建议
   `INSERT INTO admin_ip_whitelist (cidr, note) VALUES (...)`，但当前 V88 表结构
   `id BINARY(16) NOT NULL` 无默认值/无自增，实际执行报
   `ERROR 1364 (HY000): Field 'id' doesn't have a default value`（证据 `test-a-error-message-sql-attempt.log`）。
   文案应补 `id` 列并说明必须是 **UUIDv7**（见下条）。
2. **手工播种必须用 UUIDv7**：用 MySQL `UUID()`（v1）播种时，启动校验读表抛
   `IllegalArgumentException: PublicId 只接受 UUIDv7，实际版本 1`，随后按 fail-closed 拒绝启动
   （行为正确，但错误文案只提示"读取失败"，未指出 id 版本要求）。本报告 Test B 改用程序生成的
   UUIDv7 后通过。复现实证：`test-b-uuidv1-seed-read-failure.log`（exit code=1，含
   `PublicId 只接受 UUIDv7，实际版本 1` 与 fail-closed 包装异常的完整栈）。
3. 上述两点不改变三条 R-13 结论；修复落在 `AdminIpWhitelistStartupCheck` 的错误文案/（可选）SQL 里，
   属于后续小改动（本任务禁止改源码）。

## 4.1 证据文件索引

| 文件 | 内容 |
|---|---|
| `test-a-prod-empty-whitelist.log` | Test A 全量启动日志（Flyway V1→V95、`adminIpWhitelistStartupCheck` 拒绝启动、exit=1） |
| `test-a-error-message-sql-attempt.log` | 错误文案示例 SQL 实跑失败（`ERROR 1364 Field 'id' doesn't have a default value`） |
| `test-b-seed-whitelist-valid-uuidv7.log` | 合法 UUIDv7 播种 SQL 与结果 |
| `test-b-startup-success.log` | Test B 全量启动日志（强校验通过、Tomcat 8082、Started）|
| `test-b-uuidv1-seed-read-failure.log` | UUIDv1 播种 → 读取失败 fail-closed 原始栈（Repro） |
| `test-c1-empty-allowlist.log` / `-response.json` | 空白名单 → 403 ACCESS_DENIED“白名单未配置” |
| `test-c2-allowed.log` / `-response.json` | 命中白名单 → 503 CAPABILITY_NOT_CONFIGURED（非 403） |
| `test-c3-not-matching.log` / `-response.json` | 配置但不命中 → 403“不在白名单” |
| `test-c-results-summary.txt` | 三个回调场景的状态码/错误码/来源 IP 摘要 |
| `db-state-final.log` | 隔离库白名单行与 flyway 最新版本（V95 success=1） |
| `cleanup.log` | 两轮容器/卷清理记录 |
| 本 README | 边界、命令模板、三条结论、额外发现、未验证项 |

## 5. 清理记录

见 `cleanup.log`：
- 第一轮：删除 `r13-runtime-app-a/b/c/d`、`r13-runtime-mysql` 容器及 MySQL 匿名卷
  `2b4aaebe3c47…`（已 `docker volume rm`）。
- 第二轮（为"UUIDv1 播种→读取失败"补原始日志）：删除 `r13-runtime-app-repro`、`r13-runtime-mysql`。
- 终态验证：无 `r13-runtime-*` 容器、无 `r13-*` 卷残留。
`feige-v2-net` 是既有网络，未创建/删除；现网 compose 容器（feige-v2-mysql / redis / rabbitmq /
backend-2 / nginx 等）全部保持运行，未被触碰（`docker ps` 复核）。

## 6. 未覆盖 / 未验证

- prod profile 的**全量启动成功**（生产能力矩阵需要真实外部能力，本机不具备，见结论 B 说明）。
- `EVENTS_TRANSPORT=rabbit` 的真实 MQ 消费链路（为隔离 staging 队列未启用；与 R-13 三个判定无关）。
- nginx 边缘 `callback-ip.inc` 与解应用层白名单的**双层联合**验证（边缘已 deny all 基线，需在部署环境做）。
- k8s 部署面（prod overlay 是否把 `FEIGE_V2_ADMIN_IP_WHITELIST_REQUIRED` / `PAYMENT_CALLBACK_IPS`
  注入，属部署清单任务）。
- 多副本同时启动时的校验行为：校验是每副本启动各跑一次（只读 `list()`，无写操作，天然幂等）。
