# Feige Campus V2 — 工程代理指引

## 当前交付边界

本仓库按 V2-only 交付。唯一后端是 `server-v2`，客户端新功能只能落在各自的 `src/v2/`，唯一业务 API 前缀为 `/api/v2/**`。V1 目录和文档可能为审计历史保留，但不能作为构建、运行、迁移、发布、回滚或兼容实现依据；禁止重新引入 V1 路由、双写、影子流量或回切旧应用。

发布状态必须以当轮命令输出和外部环境证据为准。单元测试、静态门禁通过不等于 staging 或生产可用；Docker-backed 集成、恢复演练、真实通知/支付回调、对象存储和目标集群未实测时，明确记为未验证。

## 技术栈

- 后端：Java 21、Spring Boot 4.1、Maven 多模块、jOOQ、Flyway、Spring Security
- 小程序：Taro 4.3、Vue 3、TypeScript
- 管理后台：Vue 3、Element Plus、Vite 8、TypeScript
- API 契约：`packages/api-contract/openapi.yaml` 与生成的 TypeScript 类型
- 中间件：MySQL 8.4、Redis 7.4、RabbitMQ 4.4（staging 实切现役；B4 升级与 4.3 恢复演练证据见 audit-evidence/b4-recovery43-staging-smoke-20261006.txt；4.3→4.4 升级与恢复演练证据见 audit-evidence/b5-rabbitmq44-upgrade-smoke-20261114.txt）、可选 Elasticsearch 8.17
- 部署与观测：`docker-v2/`、`k8s-v2/`、Nginx、Prometheus、Grafana、Alertmanager

## 目录职责

```text
server-v2/                    后端 Maven reactor；启动模块为 feige-bootstrap
apps/mini-program/src/v2/     V2 小程序
apps/admin/src/v2/            V2 管理后台
packages/api-contract/        OpenAPI 契约、生成类型和契约测试
packages/api-core/            共享请求、缓存隔离、去重和 token 刷新能力
scripts/v2/                   V2 门禁、部署编排、备份与恢复演练
docker-v2/                    Compose staging 运行拓扑及观测资产
k8s-v2/                       Kubernetes staging/production 清单
docs/operations/V2-*.md       当前 V2 发布、运维和恢复手册
audit-evidence/               带时间戳的验证输出；不得用旧报告冒充当前证据
```

## 构建、运行与测试

前端从仓库根目录运行：

```bash
pnpm install --frozen-lockfile
pnpm dev:admin
pnpm dev:mini
pnpm api:generate
pnpm type-check
pnpm test
pnpm build
```

后端在 `server-v2/` 运行：

```bash
cd server-v2
mvn -B -ntp clean test
mvn -B -ntp -Pintegration test
mvn -B -ntp -Pci verify -DskipTests
# 本地裸跑必须带 EVENTS_TRANSPORT=rabbit：缺省是 memory（投递即成功、无下家、重启即丢），
# 事件驱动功能（通知/审核结论触达/积分）会全部静默失效且无报错（2026-11-01 实测）。
# compose 拓扑由 docker-v2/.env 提供该变量，裸跑联调（连 compose 中间件）时按下例补齐。
EVENTS_TRANSPORT=rabbit FEIGE_APP_PASSWORD=... REDIS_PASSWORD=... RABBITMQ_PASSWORD=... \
mvn -B -ntp spring-boot:run -pl feige-bootstrap -am
```

应用主类为 `com.feige.v2.bootstrap.FeigeV2Application`，开发 HTTP 端口默认 `8092`。集成测试需要可用 Docker daemon；构建返回 `BUILD SUCCESS` 仍须检查 Surefire 报告和 skipped 数。CI 中 `assert-surefire-ran.mjs` 的阈值是防止空跑的护栏，不会自动解除发布清单登记的跳过项。前端联调注意：`pnpm dev:admin` 经 turbo 会过滤 `V2_ADMIN_PROXY_TARGET` 等环境变量，需要覆盖代理目标时直接在 `apps/admin` 目录用 `pnpm dev` 启动（2026-11-01 实测）。

小程序包体是硬约束：主包/单分包 ≤ 2M、分包合计 ≤ 30M，超限上传被拦（`bigPackageSizeSupport` 只放宽预览与真机调试）。当前 `apps/mini-program/src/app.config.ts` 为主包 7 页 + 20 条分包（`v2/pages-trade` 多页 + 19 个单页分包 `root: 'v2/pages/<page>', pages: ['index']`），主包约 1.93MB，只剩 ~70KB 余量：新增页面默认进分包，加进主包前先复算 `dist-weapp`。`pages` 必须写字面量数组、分包逐条写开——`config-build-manifest.spec.ts`、`route-entry-matrix.spec.ts`、`action-token-matrix.spec.ts` 按静态文本解析注册表，抽成常量或用 `map` 生成会让门禁读不到。改 `app.config.ts` 后跑 `pnpm build:weapp` 并用 `dist-weapp/app.json` 复算主包（总量 − 各分包）。

## V2 门禁

在仓库根目录运行：

```bash
node scripts/v2/assert-v2-only.mjs
node scripts/v2/assert-v2-only.mjs --selftest
node scripts/v2/check-schema-catalog.mjs
node scripts/v2/check-contract-sync.mjs
node scripts/v2/audit-lowcode-style-consumption.mjs --check  # 低代码组件声明了样式键、却被自带卡面盖住（covered>0）直接失败
node scripts/v2/check-editor-budget.mjs  # 编辑器路由 chunk + manifest 静态依赖 gzip ≤500KB；需先构建 apps/admin
node scripts/v2/check-v2-migrations.mjs
node scripts/v2/check-baseline-table.mjs
node scripts/v2/check-ledger-intact.mjs
node scripts/v2/check-docs-index.mjs
node scripts/v2/check-metric-emission.mjs
node scripts/v2/check-metrics-contract.mjs
node scripts/v2/check-gate-runtime.mjs --json
node scripts/v2/check-setting-consumers.mjs   # 设置键必须有生产消费方、且必须登记进注册表 ENTRIES（否则 admin 保存 400 存不进去）；已知未接线的写在脚本内 ALLOWED_UNWIRED
node scripts/v2/check-setting-consumers.mjs --selftest
node scripts/v2/check-deadline-honouring.mjs  # 超时 apply 分支必须与扫描同源（deadline/落库字段/热配置），不得只读静态常量；B 段守五枚窗口（支付/发货/买家确认/退款审核/二手评价）必须有业务调用点；接口层（feige-web）不得自算窗口，也不得直读 TradeDeadlinePolicy 静态值
node scripts/v2/check-deadline-honouring.mjs --selftest
node scripts/v2/check-i18n-keys.mjs   # 源码里写死的 t('mini.xxx')/t('admin.xxx') 必须在四种语言词典里解析到；写错命名空间会把 key 原样印到界面
node scripts/v2/check-i18n-keys.mjs --selftest
```

变更 API 时同步修改 OpenAPI、生成类型、前后端实现及契约测试，然后运行 `pnpm api:generate`、`pnpm type-check`、`pnpm test` 和 `node scripts/v2/check-contract-sync.mjs`。变更数据库时新增 Flyway `V*` 与对应 rollback `U*`，并运行迁移门禁及迁移集成测试。`scripts/security-gate.sh` 是旧入口并已 fail-closed；不要把它当成 V2 安全扫描，实际安全门禁见 `.github/workflows/ci-v2.yml` 和 `docs/operations/V2-RELEASE-CHECKLIST.md`。

## 实现约定

- 所有租户敏感读写都由可信身份上下文提供 tenant/school scope；不能信任请求体或查询参数中的租户 ID。
- 金额核心是 `com.feige.v2.kernel.money.Money` 值对象（long minor 分单位 + String currency）；与外部边界（契约 DTO、DB、支付渠道）转换时才用 `BigDecimal`，禁止全链路裸传 BigDecimal 或浮点。账务、支付、提现和结算写入必须具备事务边界、幂等约束和并发回归测试。
- 事件消费按至少一次投递设计，持久化事件需幂等；不得把内存传输配置描述为持久可靠队列。
- 用 DTO/契约类型承接外部输入，校验权限和状态转换，避免实体绑定、越权读写及 mass assignment。
- 行为修复先添加能复现旧错误的测试，再实现最小修复；完成前运行相关测试和共享门禁。
- 新增能力必须端到端闭环（契约、授权、存储、前端、失败态、可观测性与测试）；未配置的外部能力必须显式降级或拒绝，不能伪装成功。
- 不提交真实密钥、用户隐私、生产数据或本地构建产物；不删除、不覆盖与当前任务无关的工作树改动。

## 部署与发布

- 本地/staging Compose 唯一入口：`docker-v2/docker-compose.yml`，模板：`docker-v2/.env.example`。
- Kubernetes 清单：`k8s-v2/overlays/staging` 与 `k8s-v2/overlays/production`；部署前先运行 `scripts/v2/verify-deploy.ps1` 并渲染 Kustomize。
- 发布步骤、停写闸门、审批证据和阻断条件以 `docs/operations/V2-RELEASE-CHECKLIST.md` 为准。
- 备份/恢复以 `docs/operations/V2-RECOVERY-DRILL.md` 和 `scripts/v2/` 对应脚本为准。
- `docker-v2/` 是单副本 staging 基线，不构成生产 HA 证明。生产切换前必须验证外部 HA 中间件、密钥、TLS、跨故障域备份、恢复、告警送达和回滚决策。
- V1 启动/发布遗产（旧 `docker/`、`k8s/`、根目录 `docker-compose*.yml`、`scripts/blue-green-*.sh` 及其 `cd.yml`/`cd-k8s.yml` 工作流）已于 2026-10-04 在 git 树整体删除；本机工作区若有未跟踪残留（如 `docker/` 空壳目录、`docker/monitoring/.env` 模板）属本地残留，可手动清理，不得重新引入 V1 路由、双写、影子流量或回切旧应用。

## 文档

- [`README.md`](README.md)：V2 开发入口和证据边界
- [`docs/README.md`](docs/README.md)：现行文档索引与历史归档标记
- [`docs/operations/V2-RELEASE-CHECKLIST.md`](docs/operations/V2-RELEASE-CHECKLIST.md)：发布判据
- [`docs/operations/V2-OPERATIONS.md`](docs/operations/V2-OPERATIONS.md)：症状排查及已知缺口
- [`docs/operations/V2-RECOVERY-DRILL.md`](docs/operations/V2-RECOVERY-DRILL.md)：恢复演练
- [`docs/operations/V2-EVIDENCE-POLICY.md`](docs/operations/V2-EVIDENCE-POLICY.md)：审计证据生成、引用与 7 天失效判据规范
- [`docs/architecture-v2/OBSERVABILITY.md`](docs/architecture-v2/OBSERVABILITY.md)：指标、告警、runbook 契约
- `audit-findings/`：历史审计报告，仅代表各自审查时点
