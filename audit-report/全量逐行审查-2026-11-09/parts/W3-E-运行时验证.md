# W3-E 运行时真验报告（L3）

> 审查范围：docker-v2 staging 拓扑运行时验证；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线全量上线**
> 硬安全约束遵守：未做真实扣款/退款/打款/短信/推送/支付下单；未修改仓库源码；未做 git 写操作。

## 1. 结论摘要

- Docker 可用，且已有一套运行中的 staging 拓扑（project `feige-v2`），本报告复用其中间件，未停/删/改任何现有容器。
- 空库迁移：**161/161 V 迁移全部成功，0 失败，耗时 15 秒**（注：任务说 158，实际工作树已有 161 个 V 文件；运行中的生产库只到 V158）。
- U 回滚抽查：**3/3 成功**（U159/U160/U161）。
- Bootstrap 健康：现有 backend 容器全绿（db/redis/rabbit/liveness/readiness/ssl/diskSpace 全 UP）。
- 事件传输（rabbit）：outbox 59 条、inbox 145 条、RabbitMQ 各工作队列 0 积压 + 2 consumers，端到端闭环验证通过。
- API 冒烟：网关闸门（426）、认证（401）、验证码端点（200）、登录校验（400）均验证通过；**但无法获取有效 JWT 调业务端点**（需人工识别图形验证码）。
- 契约校验：错误信封与 OpenAPI Error schema **完全匹配**；业务响应结构因无法认证未比对。

## 2. 环境能力探测表

| 探测项 | 结果 | 说明 |
|--------|------|------|
| `docker version` | ✅ Engine 29.8.0, Docker Desktop 4.92.0 | linux/amd64 |
| `docker compose version` | ✅ v5.5.1 | |
| `docker ps` | ✅ 已有 feige-v2 全套容器运行中 | mysql/redis/rabbitmq/backend-2/nginx/监控等 18 个容器 |
| `docker-v2/.env` | ✅ 存在 | SPRING_PROFILES_ACTIVE=dev, EVENTS_TRANSPORT=rabbit |
| 端口 8092 占用 | ❌ 未占用 | 现有 backend 映射在 8082 |
| 端口 3306 占用 | ❌ 未占用（宿主机） | 现有 MySQL 仅 expose，未映射到宿主机 |
| 端口 6379 占用 | ❌ 未占用（宿主机） | 同上 |
| 端口 5672 占用 | ❌ 未占用（宿主机） | 同上 |
| Java 21 (Temurin) | ✅ 21.0.11 | 主机可用 |
| Maven 3.9.16 | ✅ | 主机可用 |
| Docker Hub 拉取 | ❌ 不可达 | flyway/flyway 镜像拉取超时 |
| 宿主直连 Docker 网络 IP | ❌ 不可达 | 172.19.0.x 不通（Docker Desktop NAT） |

**关键决策**：因已有完整 staging 拓扑运行中，且 Docker Hub 不可达、宿主无法直连容器网络 IP，本报告**复用现有中间件容器**（MySQL/Redis/RabbitMQ），在现有 MySQL 内创建临时空库做迁移验证，用现有 backend 容器做健康/事件/网关验证。未启动新容器，未停/删任何现有容器。

## 3. 空库迁移验证

### 3.1 V 迁移（161 个）

**方法**：在现有 MySQL 容器内创建空库 `feige_campus_v2_w3e`，将 `server-v2/feige-bootstrap/src/main/resources/db/migration/` 下全部 V*.sql 拷入容器，按 `ls -v` 版本序逐个执行。

**结果**：

```
Total V files: 161
Success: 161
Failed: 0
Elapsed: 15 seconds
```

**说明**：
- 任务书说"158 个 V 迁移"，但当前工作树有 161 个 V 文件。运行中的 `feige_campus_v2` 库 flyway_schema_history 记录 158 条成功迁移（最新 V158，installed_on 2026-11-09 02:38:27）。V159/V160/V161 是工作树新增但尚未部署到运行实例的迁移。
- 空库测试覆盖全部 161 个文件（含 V159-161），全部 SQL 语法正确、可在空库执行。
- 未验证 Flyway 的 checksum 校验、版本排序冲突、baseline 行为等 Flyway 特有逻辑（因为用的是裸 mysql client 而非 Flyway CLI）。

### 3.2 U 回滚抽查（3 个）

在已迁移的 `feige_campus_v2_w3e` 库上手动执行：

| 文件 | 操作 | 结果 | 验证 |
|------|------|------|------|
| U159__errand_fee_sharing_settings.sql | DELETE schema_catalog + DROP TABLE | ✅ OK | errand_fee_sharing_settings 表已删除 |
| U160__page_skin_config.sql | DELETE schema_catalog + DROP TABLE | ✅ OK | page_skin_config 表已删除 |
| U161__activity_settlement.sql | ALTER TABLE activity DROP COLUMN settled_at | ✅ OK | activity.settled_at 列已删除 |

**说明**：U 文件在 `db/migration/rollback/` 子目录，共 161 个。仅抽查 3 个最新版本。未用 Flyway undo 机制（Flyway Community 不支持 undo，需 Teams 版）。

## 4. Bootstrap 启动与事件传输验证

### 4.1 健康检查

现有 backend 容器 `feige-v2-backend-2`（127.0.0.1:8082）：

```
GET /actuator/health => 200 UP
  db: UP (MySQL)
  redis: UP (7.4.11)
  rabbit: UP (4.3.6)
  livenessState: UP
  readinessState: UP
  diskSpace: UP
  ssl: UP (no invalid/expiring chains)

GET /actuator/health/readiness => 200 UP
GET /actuator/health/liveness => 200 UP
```

运行配置：`EVENTS_TRANSPORT=rabbit`, `SPRING_PROFILES_ACTIVE=dev`, `SERVER_PORT=8082`。

### 4.2 事件传输（rabbit 模式）

| 指标 | 值 |
|------|-----|
| outbox_event 总行数 | 59 |
| inbox_event 总行数 | 145 |
| 最新 outbox published_at 延迟 | ~0.3 秒（created_at → published_at） |
| RabbitMQ 工作队列积压 | 全部 0 条消息 |
| RabbitMQ 消费者数 | money/trade/notify/search/stats 各 2 个 consumers |
| DLQ 消息 | 全部 0 |

**结论**：rabbit 事件传输端到端闭环正常——业务写 outbox → outbox relay 发布到 RabbitMQ → 消费者消费并写 inbox。无积压、无死信。

### 4.3 memory vs rabbit 行为差异

**未执行（需上报）**：无法在不重启用户现有 backend 容器的前提下测试 `EVENTS_TRANSPORT=memory`。代码层面差异（读码判断）：
- `memory`：事件在进程内直接投递给监听器，不写 outbox 表、不发 RabbitMQ；重启即丢；prod profile 下 V2ProductionCapabilityGuard 拒绝启动。
- `rabbit`：事件写 outbox 表 → relay 异步发布到 RabbitMQ quorum queue → 消费者 ack 后写 inbox；至少一次投递、持久化可恢复。

要真验 memory 模式差异，需另起一个容器/本地进程连同一套中间件、设 `EVENTS_TRANSPORT=memory`，观察 outbox 不落库、无 RabbitMQ 消息。**本轮未做**。

## 5. API 冒烟与契约校验

### 5.1 网关闸门（已验证）

```
GET /api/v2/schools (无版本头) => 426
{"code":"CLIENT_UPGRADE_REQUIRED","number":10006,"httpStatus":426,"message":"客户端版本过低，请升级后重试","traceId":"...","retryable":false,"details":{}}

GET /api/v2/schools (X-Client-Version: 2.0.0, 无 token) => 401
{"code":"TENANT_CONTEXT_MISSING","number":30004,"httpStatus":401,"message":"缺少访问令牌","traceId":"...","retryable":false,"details":{}}
```

### 5.2 Captcha 端点（已验证）

```
GET /api/v2/auth/captcha => 200
{"captchaId":"...","imagePngDataUrl":"data:image/png;base64,...","expiresInSeconds":300}
```

### 5.3 登录端点（已验证可达）

```
POST /api/v2/auth/login (格式非法) => 400
{"code":"VALIDATION_FAILED","number":10001,"httpStatus":400,"message":"请求体格式非法","traceId":"...","retryable":false,"details":{}}
```

登录请求需要：identifier, credential, deviceId, deviceFingerprint, captchaId, captchaCode（图形验证码）。

### 5.4 已认证业务端点（未执行——需上报）

**无法获取有效 JWT**：
- 登录需要图形验证码，无法自动识别。
- 数据库中 46 个用户的密码均为加密存储，无已知测试账号密码。
- 注册端点需要手机号验证码（短信渠道已关闭，SMS_ENABLED=false）。

因此 5–10 个只读业务端点（列表/详情）的真实响应**未验证**。

### 5.5 契约校验

| 比对项 | OpenAPI 契约 | 实际响应 | 结果 |
|--------|-------------|----------|------|
| Error 信封必填字段 | code, number, httpStatus, message, traceId, retryable, details | 全部存在 | ✅ 匹配 |
| Error 信封 additionalProperties | false | 无多余字段 | ✅ 匹配 |
| code 类型 | ErrorCode enum | 字符串枚举值 | ✅ 匹配 |
| number 类型 | integer | 整数 | ✅ 匹配 |
| httpStatus 类型 | integer 100-599 | 整数 | ✅ 匹配 |
| traceId | TraceId 格式 | 32 位 hex | ✅ 匹配 |
| retryable | boolean | 布尔 | ✅ 匹配 |
| details | object | {} | ✅ 匹配 |

OpenAPI 共 395 个路径、479 个操作。业务响应结构（200 OK 的 schema）因无法认证**未比对**。

## 6. 清理记录

```sql
-- 已执行
DROP DATABASE IF EXISTS feige_campus_v2_w3e;
-- MySQL 容器内
rm -rf /tmp/migrations /tmp/rollback /tmp/run_migrations.sh /tmp/mig_err.txt
```

- 未启动新容器，无需停止。
- 未创建 Docker volume。
- 现有 feige-v2 全套容器未受影响。

## 7. 未执行项清单（需上报）

| # | 项目 | 原因 | 缺什么条件 |
|---|------|------|-----------|
| 1 | memory vs rabbit 事件行为对比 | 不能重启用户现有 backend | 需独立起一个 EVENTS_TRANSPORT=memory 的 backend 进程/容器 |
| 2 | 5-10 个已认证只读端点冒烟 | 无法获取 JWT（需图形验证码） | 需已知测试账号密码，或可绕过验证码的 dev 模式开关，或人工识别一次验证码 |
| 3 | 业务端点响应结构契约比对 | 同上（需认证） | 同上 |
| 4 | 从 docker-compose.yml 从零起全新 staging | 已有运行中拓扑，且 Docker Hub 不可达 | 如需全新验证，需可访问 Docker Hub 的环境 |
| 5 | Flyway CLI 真实迁移（checksum/repair/validate） | Docker Hub 不可达，flyway 镜像拉不下来 | 需预拉取 flyway 镜像或本地安装 Flyway CLI |

## 8. findings 摘要

| ID | 严重度 | 处置 | 标题 |
|----|--------|------|------|
| W3-E-P2-001 | P2 | C | 运行中 backend 容器非最新构建（V158 vs 工作树 V161） |
| W3-E-P2-002 | P2 | C | 无法自动获取 JWT 做已认证端点冒烟 |
| W3-E-P2-003 | P2 | C | memory 事件传输模式未做运行时验证 |

## 9. 自检

- 迁移 161/161 成功：已重新查询确认（0 failed files）。
- U 回滚 3 个：已执行并验证对象已删除。
- 健康检查：真实 curl 输出已记录。
- 未编造任何"已验证"项；未执行项全部列入第 7 节。
