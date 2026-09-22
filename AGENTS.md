# 肥哥校园 (Feige Campus) — AI 代理指引

## 项目概览

肥哥校园是一个全栈校园社区系统，采用前后端分离架构。

**技术栈：**
- 后端：Java 21 + Spring Boot 3.5 + MyBatis-Plus 3.5 + Flyway (V1~V60) + ShardingSphere (可选 sharding profile)
- 前端-小程序：Taro 4.2 + Vue3 + TypeScript
- 前端-管理后台：Vue3 + Element Plus 2.9 + Vite 6
- 数据与中间件：MySQL 8.4 + Redis 7.4 + RabbitMQ 3.13 + Elasticsearch 8.17 (可选)
- 部署：Docker Compose (蓝绿) / Kubernetes (staging/production + canary) + Nginx

## 项目结构

```
feige-campus/
├── server/              ← 后端 (Maven 聚合工程，packaging=pom)
│   ├── feige-common/    ← 通用模块 (安全/异常/工具/配置/内部API共享DTO)
│   ├── feige-service/   ← 业务逻辑 (Entity/Mapper/Service/MQ/Saga/Sharding)
│   └── feige-web/       ← Web 层 (Controller/Security/Config/WebSocket；Flyway 迁移在 src/main/resources/db/migration)
├── apps/
│   ├── mini-program/    ← 小程序 (@feige/mini-program)
│   └── admin/           ← 管理后台 (@feige/admin)
├── packages/            ← 共享包 (pnpm workspace)
│   ├── api-core/       ← 两端共享请求层 (缓存隔离/请求去重/401 刷新队列)
│   ├── i18n/           ← 国际化
│   ├── page-renderer-schema/  ← 页面渲染 schema
│   ├── shared-types/   ← 共享类型定义
│   └── ui/             ← 共享 UI 组件
├── docker/             ← Nginx / MySQL init / ES 账号脚本 / 监控栈 / 备份
├── k8s/                ← Kubernetes 部署配置 (base + overlays + middleware + verify-deploy.sh)
├── scripts/            ← 蓝绿发布/回滚脚本、门禁检查脚本 (check-*.mjs、security-gate.sh、export-openapi.sh)
├── docs/               ← 项目文档
│   ├── operations/     ← 当前运维事实：发布回滚 / 数据库迁移 / 已知问题
│   ├── admin-api.md    ← 管理端接口清单
│   └── (其余)          ← 历史审计报告存档，见 docs/README.md
└── audit-findings/     ← 两轮全库审计报告 (r01~r19, v2-d1~d5, pm-*, docs-audit)
```

## 构建和运行命令

### 前端 (pnpm + turbo)

```bash
# 安装依赖
pnpm install

# 开发模式
pnpm dev              # 启动所有前端应用
pnpm dev:admin        # 仅管理后台 → http://localhost:3100
pnpm dev:mini         # 仅小程序 → 微信开发者工具

# 构建
pnpm build            # 构建所有前端
pnpm build:admin      # 仅管理后台
pnpm build:mini       # 仅小程序

# 代码质量
pnpm lint             # ESLint 检查并自动修复
pnpm type-check       # TypeScript 类型检查
pnpm format           # Prettier 格式化

# 测试
pnpm test             # 运行测试 (在对应 apps/packages 中)
```

### 后端 (Maven)

```bash
cd server

# 编译
mvn clean compile

# 运行测试
mvn test                          # 单元测试
mvn test -Dgroups=integration     # 集成测试
mvn test -Dsurefire.excludedGroups=  # 运行所有测试

# 启动（server/ 是聚合工程，spring-boot-maven-plugin 只在 feige-web 注册，必须指定模块）
mvn spring-boot:run -pl feige-web -am      # 默认端口 8082
# 或: cd feige-web && mvn spring-boot:run

# 代码质量
mvn spotbugs:check -Pci           # SpotBugs 静态分析
mvn dependency-check:check        # 依赖漏洞检查

# 打包（产物 feige-web/target/feige-campus.jar）
mvn clean package -DskipTests
```

### 门禁脚本（发布前必跑，仓库根目录执行）

```bash
node scripts/check-api-route-sync.mjs        # 前后端路由断链 = 0
node scripts/check-api-types.mjs             # API 类型契约
node scripts/check-migration-consistency.mjs # Flyway 版本连续 + 最新迁移有 rollback/U*
node scripts/v2/check-v2-migrations.mjs          # server-v2 的 Flyway：版本连续 + 每条 V 有 rollback/U*（上一条只看 V1 的 server/ 目录，管不到 server-v2）
node scripts/v2/assert-surefire-ran.mjs --min-tests=1500 --max-skipped=2   # 反假绿：须在 server-v2 的 `mvn test` 之后跑——它读 surefire 报告不读 Maven 摘要，"BUILD SUCCESS + 0 例"是可能同时出现的；skipped 有上限（skip 不计入通过）（判据与下限依据见 docs/operations/V2-RELEASE-CHECKLIST.md §2.1）
node scripts/v2/check-ledger-intact.mjs                        # 共享追加式台账（docs/architecture-v2/HANDOFF-*、EXECUTION-STATUS）不得被写坏：只判"少了什么"（行数/节/小节），改标题与整节挪号都不红。8 个会话共用这两个文件，同日两起事故一起是整节被抹、一起是脚本截成 0 字节；CI 里 --against=HEAD^ 只覆盖最近一笔，主力是**提交前本地这一跑**
node scripts/check-pii-masking.mjs           # PII 脱敏
./scripts/security-gate.sh                   # 安全门禁汇总
./scripts/check-env-consistency.sh           # application.yml 与 .env.example 变量一致
```

### Docker 部署

```bash
# 开发环境 (仅中间件；elasticsearch 挂在 profile "es" 下，显式指定服务名会自动激活)
docker compose up -d mysql redis rabbitmq
docker compose --profile es up -d elasticsearch   # 可选

# 完整部署
cp .env.example .env              # 配置环境变量
docker compose up -d              # 启动所有服务
# 启用 ES 搜索需双条件: --profile es 起容器 且 .env 中 ES_ENABLED=true；否则搜索走 MySQL LIKE 降级

# 生产蓝绿发布 / 回滚（详见 docs/operations/RELEASE-AND-ROLLBACK.md）
./scripts/blue-green-deploy.sh
./scripts/blue-green-rollback.sh
```

## 模块职责

### 后端模块

**feige-common (通用模块)**
- 安全工具：JwtUtils, RsaUtils, SecurityUtils
- 异常处理：GlobalExceptionHandler, ErrorCode
- 通用工具：MessageUtils, PasswordUtils
- 事件定义：ClockInPaymentEvent, ScoreRedeemEvent

**feige-service (业务模块)**
- 领域模型：content, user, payment, social, errand, course, operation, rating, trade, ai
- 每个领域包含：entity/, mapper/, service/, service/impl/
- 消息队列：mq/ (PaymentCallbackConsumer, EsIndexConsumer, NotificationConsumer, DeadLetterConsumer, MessageProducer, MqIdempotentService)
  - 五类队列（声明在 feige-web `RabbitMQConfig` / `AIMqConfig`）：`feige.payment.callback.queue`（无 TTL，手动 ACK）、`feige.es.index.queue`（1h TTL）、`feige.notification.queue`（24h TTL）、`feige.ai.*.queue`（AUTO ACK，`aiListenerContainerFactory`）、`feige.dlx.queue`（死信，payment 类有限重投 3 次后落 `PAYMENT_DLX` 补偿记录）
  - 队列参数变更须在维护窗口删队列重建（RabbitMQ 不允许原地变更），见 docs/operations/RELEASE-AND-ROLLBACK.md
- 分布式事务：saga/ (SagaOrchestrator, ErrandOrderSaga — 当前无生产调用方)
- 分库分表：sharding/ (ShardingDataConsistencyChecker，默认不启用)
- 定时任务：domain/payment/task/PaymentScheduledTasks（补偿重放/跑腿履约对账/超时关单）、domain/user/task/UserScheduledTasks 等，均带 ShedLock

**feige-web (Web 层)**
- 控制器：controller/ (按业务领域划分)；controller/admin/ 25 个管理端 Controller 清单见 docs/admin-api.md
- 安全过滤：security/ (JwtAuthenticationFilter, RateLimitAspect, PaymentCallbackIpFilter, PublicApiAuthorizationManager)
- WebSocket：ws/ (ChatWebSocketHandler, RemindWebSocketHandler, WebSocketSessionRegistry)
- 配置：config/ (RabbitMQConfig, AIMqConfig, CacheConfig, SecurityConfig, ShardingFlywayConfig, ProductionSecurityValidator)
- DTO/VO：dto/, vo/
- 数据库迁移：src/main/resources/db/migration/V*.sql（+ rollback/U*.sql、sharding/V_sharding_001）

### 前端模块

**packages/api-core (共享请求层)**
- admin 与 mini-program 共用：按 token 指纹 + school 隔离的响应缓存、请求去重、401 刷新队列
- 修改它会同时影响两端，需跑 `apps/admin/src/api/core.spec.ts` 与小程序对应用例

**apps/admin (管理后台)**
- Vue3 + Element Plus + Pinia
- 路由：router/
- 状态管理：stores/
- API 层：api/
- 视图：views/ (按功能模块划分)

**apps/mini-program (小程序, V2-only)**
- Taro 4.2 + Vue3（V1 页面/分包/Pinia/i18n 已随 V1 后端下线删除）
- 无分包：全部 13 个页面在主包，路径 `src/v2/pages/<name>/index`（tabBar：feed/dm-list/profile）
- API 层：src/v2/services/api/（自研 V2 client，只调 /api/v2/**，契约类型来自 packages/api-contract 生成物）

## 关键约定

### 后端约定

1. **并发安全**
   - 使用 CAS (Compare-And-Swap) 防止并发竞态
   - 关键操作添加 @Transactional
   - Redis + DB 双写时注意原子性

2. **安全规范**
   - 所有金额计算使用 BigDecimal
   - 敏感操作添加权限校验 (requireAdmin)
   - 使用 DTO 接收参数，避免 Mass Assignment
   - 密码使用 BCrypt，不使用 MD5

3. **API 规范**
   - RESTful 风格
   - 统一返回 CommonResult<T>
   - 错误码使用 ErrorCode 枚举
   - 限流使用 @RateLimit 注解

4. **数据库**
   - MyBatis-Plus 作为 ORM
   - 主键使用雪花算法或自增
   - 软删除使用 is_deleted 字段
   - 时间字段使用 LocalDateTime

### 前端约定

1. **TypeScript**
   - 严格模式
   - 使用接口定义类型
   - 避免 any，使用 unknown 或具体类型

2. **Vue3 组合式 API**
   - 使用 `<script setup lang="ts">`
   - 响应式数据使用 ref/reactive
   - 生命周期钩子：onMounted, onUnmounted 等

3. **样式**
   - UnoCSS (原子化 CSS)
   - 避免内联样式
   - 使用 CSS 变量定义主题

4. **API 调用**
   - 统一在 api/ 或 services/api/ 中定义
   - 使用 axios 实例，配置拦截器
   - 错误统一处理

## 测试策略

### 后端测试
- 单元测试：*Test.java (JUnit 5)
- 集成测试：添加 @Tag("integration")
- 测试文件位于 src/test/java/

### 前端测试
- 单元测试：*.spec.ts (Vitest)
- E2E 测试：e2e/*.spec.ts (Playwright，仅 admin)
- 测试文件与源文件同目录或 tests/ 目录

## 环境变量

开发环境使用 .env.example 作为模板（dev profile 全默认值可直接裸跑），生产环境必须配置：
- MYSQL_ROOT_PASSWORD / FEIGE_APP_PASSWORD / DB_PASSWORD
- JWT_ACCESS_SECRET / JWT_REFRESH_SECRET / PHONE_HMAC_SECRET / RSA_PRIVATE_KEY / SCHOOL_ENCRYPT_AES_KEY
- REDIS_PASSWORD / RABBITMQ_PASSWORD（/ ES_PASSWORD、ES_APP_PASSWORD 若启用 ES）
- 微信支付配置（WECHAT_MCH_ID / WECHAT_API_V3_KEY / 证书路径 / 三个回调 URL）
- PAYMENT_CALLBACK_IP_WHITELIST（prod profile 下为空会阻断启动）
- TRUSTED_PROXY_PREFIXES（不配则 X-Forwarded-For 不被信任，限流按代理 IP 计）
- SPRINGDOC_ENABLED=false
- 启用 sharding 且多实例时：WORKER_ID（雪花 workerId，`application-sharding.yml` 读取；`.env.example` 头部把它列为"幽灵变量"是过时表述）

## 常见问题

**Q: 后端启动失败？**
- 在 `server/` 根目录直接 `mvn spring-boot:run` 会报插件前缀无法解析——server 是 `packaging=pom` 聚合工程，需 `mvn spring-boot:run -pl feige-web -am` 或进入 `feige-web/` 执行
- 检查 MySQL / Redis / RabbitMQ 是否启动（三者都是启动依赖；ES 可选）
- 检查端口 8082 是否被占用
- prod profile 下 `ProductionSecurityValidator` 会校验必填密钥；`PaymentCallbackIpFilter` 在 `PAYMENT_CALLBACK_IP_WHITELIST` 为空时拒绝启动
- RabbitMQ 报 `PRECONDITION_FAILED - inequivalent arg`：队列参数与已存在队列不一致（如 `feige.payment.callback.queue` 已移除 TTL），需删队列重建，见 docs/operations/RELEASE-AND-ROLLBACK.md
- Flyway 报 `Detected failed migration`：修复脚本后 `mvn flyway:repair` 或清理失败行，不要跳版本；迁移清单见 docs/operations/DATABASE-MIGRATIONS.md
- 查看 server/logs/ 日志

**Q: 起了 Elasticsearch 容器但搜索还是走 MySQL？**
- ES 启用是双条件：`docker compose --profile es up -d` 且 `.env` 中 `ES_ENABLED=true`
- 自签证书场景需 `HTTP_SSL_INSECURE=true`（仅开发）或配置 trustStore；应用账号用 `docker/elasticsearch/create_es_user.sh` 创建

**Q: 前端依赖安装失败？**
- 使用 pnpm，不要使用 npm/yarn
- 清除缓存：pnpm store prune
- 重新安装：rm -rf node_modules && pnpm install

**Q: 单模块跑测试/编译报"找不到符号""程序包不存在""未知的状态码"，但源码明明有？**
- 本地仓库里的旧构件在作祟：`mvn test -pl feige-service`（不带 `-am`）用的是本地仓库上一次 install 的 feige-common jar，实体/枚举新加的字段、状态码全部"不存在"
- 处理：`mvn install -pl feige-common,feige-service -DskipTests` 刷新构件后重跑，或直接全 reactor `mvn test`（推荐，发布前也必须全量）

**Q: 小程序无法预览？**
- 确保使用微信开发者工具
- 检查 AppID 配置（`apps/mini-program/project.config.json`）
- API 地址硬编码在 `apps/mini-program/config/dev.ts` / `prod.ts` 的 `defineConstants`，不读 .env
- 构建命令：pnpm dev:mini

**Q: 管理端接口有哪些、权限怎么判？**
- 见 docs/admin-api.md（25 个 `controller/admin` Controller 全量表格 + 权限模型；登录仅签发 `ROLE_ADMIN`、全仓无 `super_admin` 签发，但 `ADMIN + JWT schoolId=0/空` 的平台级管理员同样命中 `SecurityUtils.isSuperAdmin` 的跨校分支——各校管理员 `schoolId≠0` 不受影响）

## 相关文档

- [README.md](./README.md) — 项目介绍、快速开始、文档地图、五轮修复变更日志
- [docs/operations/RELEASE-AND-ROLLBACK.md](./docs/operations/RELEASE-AND-ROLLBACK.md) — 发布与回滚手册（Compose 蓝绿 / K8s / 队列重建窗口）
- [docs/operations/DATABASE-MIGRATIONS.md](./docs/operations/DATABASE-MIGRATIONS.md) — 数据库迁移说明（V1~V60 / 动态 DDL / rollback / init 双路径 / sharding）
- [docs/operations/KNOWN-ISSUES-AND-OPS.md](./docs/operations/KNOWN-ISSUES-AND-OPS.md) — 已知问题与运维事项（密钥轮换 / 人工补偿 SOP / 未修登记簿）
- [docs/admin-api.md](./docs/admin-api.md) — 管理端接口清单
- [docs/README.md](./docs/README.md) — docs/ 目录索引（历史审计报告仅存档）
- [docs/开发规范手册.md](./docs/开发规范手册.md) — 编码规范
- [audit-findings/](./audit-findings/) — 两轮全库审计报告（含 docs-audit.md 文档审计与上线检查清单草案）
