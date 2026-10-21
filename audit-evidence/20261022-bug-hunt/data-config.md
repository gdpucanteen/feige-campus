# 2026-10-22 穷尽 Bug 猎杀 · 数据/迁移/配置/Docker/K8s/CI/脚本（只读）

任务：Team task-44（只读穷尽排查，输出本文件；不改源码/配置、不 git 写、不执行 apply/up/rm 等改状态命令）。
执行者：data-config-audit-2。方式：静态审阅 + 只读渲染/语法/门禁命令；未运行 Maven/测试（会写 target/），
未连真实 MySQL/对象存储/集群；未触碰并行会话 WIP 的 Jooq/Trade/secondhand 文件。

结论速览（新发现，按严重度）：
- **P0：0**
- **P1：4**（生产部署流水线两处断点、staging/prod 剖面矛盾、V95 资金表迁移窗口风险）
- **P2：28**（配置漂移/文档与实现不一致/加固缺口/CI 供应链为主）

另外 3 项**已在 `docs/operations/V2-EXTERNAL-BLOCKERS.md` 登记**，本报告不重复计为新发现（见 §6）。

---

## 1. 只读验证命令与结果（全部不改状态）

| 命令 | 结果 |
|---|---|
| `node scripts/v2/check-v2-migrations.mjs` | EXIT=0：`migrations=95, rollbacks=95, latest=V95, problems=0`（V1..V95 连续、回滚一对一、无 BOM） |
| `node scripts/v2/check-monitoring-version-alignment.mjs` | EXIT=0：CI promtool/amtool 校验镜像 tag 与 compose 运行镜像逐字一致 |
| `node scripts/v2/check-gate-runtime.mjs --json` | EXIT=0：`invokedCount=33` |
| `docker compose -f docker-v2/docker-compose.yml --env-file docker-v2/.env.example config` | EXIT=0（770 行渲染，无解析错误） |
| `kubectl kustomize k8s-v2/overlays/staging` / `production` | 均 EXIT=0（staging 渲染 535 行；production 渲染含 callbacks Ingress） |
| YAML 解析（k8s-v2 + docker-v2/monitoring + .github/workflows + compose + application.yml，35 文件，`parseAllDocuments`） | failures=0 |
| PowerShell 解析预检（`Parser::ParseFile`，4 个 .ps1）+ UTF-8 BOM 检查 | 4/4 通过，BOM 全在 |
| `node --check`（32 个 scripts/v2/*.mjs） | 32/32 通过 |
| `sh -n`（scripts/v2 + docker-v2 下 6 个 .sh） | 6/6 通过 |
| `docker ps -a`（只读观察，未启停容器） | 当前 staging 栈：backend-2/nginx/mysql/redis/rabbitmq/prometheus/grafana/cadvisor/node-exporter/minio 运行；**alertmanager=Created、alertbridge=unhealthy**；mq-definitions Exited(0) |

迁移静态扫描（95 个 V + 95 个 U）：`DROP TABLE` 0、`TRUNCATE` 0、无 WHERE 的 `DELETE` 0、
`SET FOREIGN_KEY_CHECKS` 0、`LOCK TABLES` 0；`DROP COLUMN` 1（V59，回滚 U59 为重新加列、历史数据不可恢复，已在 U59 注释登记）；
`ALTER ... MODIFY` 10 处；`ADD COLUMN NOT NULL` 31 处（多数新建表/带 DEFAULT）；`CREATE INDEX` 3 处；全库无显式 `CHARSET/COLLATE`
（依赖 `docker-v2/mysql/conf.d/my.cnf` 的 `utf8mb4 / utf8mb4_0900_ai_ci`，托管库须同配，见 P2-6）。

---

## 2. P1（4 项，建议本轮窗口内处置）

### P1-1 CI/CD 的 production deploy preflight 缺 Node 依赖 → 启用即挂
- 位置：`.github/workflows/cd-v2.yml:84-103`（preflight job）。
- 事实：preflight 只做 `actions/checkout` + `actions/setup-node`，无 `pnpm install`/`pnpm/action-setup`，随后直接跑
  `node scripts/v2/check-contract-sync.mjs` 与 `node scripts/v2/check-gate-runtime.mjs --json`；
  这两个脚本**静态 import `yaml`**（实测：`grep "^import.*from 'yaml'"` 命中；其余四条门禁只用 node 内建）。
- 触发：仓库变量 `V2_DEPLOY_ENABLED=true` 后手动触发 CD-V2（该 workflow 从未在 GitHub runner 上执行过，文件头自述）。
- 影响：preflight 在 `ERR_MODULE_NOT_FOUND: yaml` 处必红，deploy job 被 `needs: preflight` 永久阻塞 →
  R-01「部署/审批半截」的自动路径仍然不可用；且这是"启用当刻才发现"的断点。
- 置信度：高（依赖静态可证）。建议修法：preflight 增加 `pnpm/action-setup@v4` + `pnpm install --frozen-lockfile`（与 ci-v2 的 v2-purity 同款），
  或把这两个门禁改为不依赖 `yaml` 的纯读实现。

### P1-2 生产部署自动路径未加 `-Strict`，清单强校验被降级为 SKIP
- 位置：`.github/workflows/cd-v2.yml:198`：`verify-deploy.ps1 -Environment $env:TARGET_ENV -SkipDocker`（无 `-Strict`）。
- 事实：`scripts/v2/verify-deploy.ps1` 中 `-Strict` 才开启 `Test-ProductionEnvironmentValues`（:92-93）与
  「k8s 非敏感占位待替换」的 FAIL 语义（:439-440：非 Strict 时 `REPLACE_ME_*` 只判 **SKIP**）；
  手工路径 `blue-green-deploy.ps1:229-235` 对 production 明确要求 `-Strict`（注释：非严格会 SKIP 掉限流/回调白名单关键校验）。
- 影响：自动发布可带着未替换的 `REPLACE_ME_PAYMENT_CALLBACK_CIDRS`（`k8s-v2/overlays/production/callbacks-ingress.yaml:23`）/
  未注入的生产凭据清单直接 `kubectl apply -k`；严格门禁只存在于手工脚本。反过来，若简单补 `-Strict`，`cd-v2` 的 k8s 路径
  又没有 compose 所需的 24 个进程环境变量（`:110-121` 只注入 kubeconfig），会立刻 FAIL —— 说明门禁**按 compose 语义写死**，
  k8s 自动路径缺少对等模式。
- 置信度：高（代码逐行可证）。建议修法：verify-deploy 增加 `-K8sOnly`/`-SkipProcessEnv` 模式（k8s 路径只校验渲染清单/
  占位符/白名单注解，不校验 compose 进程 env），cd-v2 的 production 分支固定加 `-Strict` 并跑该模式。

### P1-3 staging/prod 剖面矛盾：模板按 prod profile 起不来；实际 staging 跑 dev profile
- 位置：`docker-v2/.env.example:14`（`SPRING_PROFILES_ACTIVE=prod`）+ 同文件 :109-146（OSS/缓存/AI/短信/推送等开关默认 **false**）
  + `application.yml:382-386`（capabilities.enforce 空=按 profile 推断）+ `server-v2/.../V2AdapterConfiguration.java:198-257`
  （能力矩阵 checks 含 search/blob/virus/ai/evidence/payment/callback/cache/notification）
  + `V2ProductionCapabilityGuard.java:88-115`（prod/staging profile 未显式降档时 enforce=true，required 空=全部）。
- 事实：按模板 `cp .env.example .env` 后 staging 以 prod profile 启动，所有能力适配器仍是拒绝式桩 ⇒ guard 在
  `afterSingletonsInstantiated` 抛异常**拒绝启动**。文档侧已承认该行为：`docs/evidence/threads-to-feige-alignment-20261006.md:307`
  （"staging 剖面触发生产能力矩阵门禁拒启，dev 是守卫自己文档的合法本地形态"），但 `.env.example`/`docker-v2/README.md`
  没有把"staging 必须先把 8+ 项能力配成真适配器，否则起不来"写成部署前置。
- 实际环境证据（只读，值不落证据）：`docker-v2/.env` 的 `SPRING_PROFILES_ACTIVE` 为 3 字符（`dev`），不是模板的 `prod`；
  `docker ps` 显示 `feige-v2-backend-2 (healthy)` —— 即当前 staging 是 **dev profile** 在跑。dev profile 会打开
  `management.endpoint.health.show-details: always`（application.yml:428-431）、关闭能力矩阵、放宽 search trust-all（:426-427），
  且 R-13 的 prod 默认（admin 白名单空表拒绝启动、callback 白名单等）不生效。
- 影响：① 新环境照模板起不来，操作员只能改 dev 绕过 → staging 长期跑 dev，**staging 证据不覆盖 prod 门禁**
  （与 AGENTS.md「staging 与 prod 同强度」冲突）；② dev 下公开只读端点 `/api/v2/health/ready` 的响应会带依赖明细（信息面扩大）。
- 置信度：高（配置 + guard 代码 + 只读环境观察三面一致）。建议修法：模板拆出 `staging`/`production` 两套 profile 说明；
  staging 若要 prod profile，必须在模板中列全能力开关的启用清单或提供 `FEIGE_V2_REQUIRED_CAPABILITIES` 子集与显式授权说明；
  禁止把 `SPRING_PROFILES_ACTIVE=dev` 作为 staging 常规形态，至少要在发布清单登记该证据缺口。

### P1-4 V95 资金表迁移的窗口/锁风险（settlement_record 全表 UPDATE + 换唯一索引）
- 位置：`server-v2/feige-bootstrap/src/main/resources/db/migration/V95__settlement_ticket_scope.sql`（tracked，mtime 2026-10-18）：
  `:21-25` `ALTER ADD COLUMN unique_suffix NOT NULL DEFAULT ''` → `:27-28` **无 WHERE 的全表 UPDATE**
  （`SET unique_suffix = CASE WHEN kind='ESCROW_REFUND' THEN business_event_id ELSE kind END`）→ `:30-32` `DROP INDEX ... / ADD UNIQUE KEY`。
- 触发/影响：`settlement_record` 是 append-only 资金事实表，随业务增长到百万行级；Flyway 在应用启动期执行，
  滚动发布窗口内**旧副本仍在写结算行**。全表 UPDATE 会持有大量行锁并写 undo/redo；随后的换唯一索引需要重建索引，
  会取元数据锁（MDL）阻塞该表写入，窗口内结算/退款/放款写入可能超时或堆积；迁移若在 UPDATE 与换索引之间中断，
  Flyway 记为 failed、库处于"新列已有值 + 旧唯一键仍在"的中间态，只能人工 repair（DDL 已隐式提交，不能事务回滚）。
- 回滚约束（已如实写在 `rollback/U95__settlement_ticket_scope.sql:4-9`）：若已有同订单多张退款工单结算行，
  旧唯一键无法重建，必须先人工归档/合并资金事实——即**回滚不是纯 DDL 操作**，需要资金侧数据手术。
- 置信度：中高（机制可证；实际风险取决于 settlement_record 生产行数，本审计不连库）。建议修法：
  拆两阶段迁移（先 nullable 列 + 分批 backfill + 后加唯一索引），用 gh-ost/pt-osc 或维护窗口 + 应用层写闸门；
  在发布清单登记该迁移的锁窗口与回滚前置。

---

## 3. P2（28 项，按类别，均带 file:line）

### Flyway / 迁移
- **P2-1 V59 DROP COLUMN 的数据不可逆**：`V59__account_phone_aggregate.sql:10` 删除 `wechat_binding.phone`；
  `rollback/U59:...` 只能恢复空列（注释已承认历史明文不可恢复）。回滚预案应写明"应用层一并回退"。
- **P2-2 多步 DDL+DML 迁移的统一风险面**：除 V95 外，`V33__ai_usage_recovery_lease.sql`（ADD NULL→UPDATE→MODIFY NOT NULL）、
  `V14__commerce_state_machine_persistence.sql:20-...`、`V37__errand_v4_fulfillment.sql:19-20` 等都是"DDL 已隐式提交后
  若后续语句失败需人工修复"。当前未见失败记录，属**发布流程必须保留的约束**：迁移失败禁止跳版本，只能 repair。
- **P2-3 无显式字符集/排序规则**：95 个迁移全部依赖服务器默认（`docker-v2/mysql/conf.d/my.cnf:5-7` 是 `utf8mb4/utf8mb4_0900_ai_ci`）。
  k8s/compose 托管 MySQL 若默认 collation 不同，跨库/跨实例 JOIN 或唯一索引比较会出现 collation 混用错误；
  建议在迁移基线显式声明 `DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci` 或把该要求写进托管库接线检查（当前仅在文件注释里）。
- **P2-4 `schema_catalog` 种子行由 45 条 INSERT 分散写入**：任何后续迁移改了表名/分类而没同步 INSERT（或在 V95 新增列后
  忘记更新 catalog）都会让 `check-schema-catalog.mjs` 与实际漂移；该门禁目前只校验目录↔期望，不校验 95 个迁移里的
  ALTER 是否反映到目录（V95 只改 settlement_record 列，属可接受；但这是长期风险点，建议迁移模板强制"新增表必须同时插入 catalog"）。

### 配置 / 模板
- **P2-5 备份文档与实现不一致（两处）**：`docker-v2/README.md:184-185` 仍写"`mysql:8.4` 镜像不含 rclone，上传分支恒降级"
  并建议宿主机计划任务；而 `docker-v2/backup/Dockerfile`（R-04 收口）已装 rclone、compose:609 用 `feige-v2-backup:8.4-rclone`。
  同时 `docker-v2/docker-compose.yml:599-604` 的注释也仍是"这个镜像里没有 rclone ⇒ 上传分支永不生效"。
  影响：值班会误判"跨故障域备份不可能"，与已落地的 R-04 修复相反。
- **P2-6 `BACKUP_INTERVAL_SECONDS` 是死旋钮**：`.env.example:163` 与 `docker-v2/README.md:181` 宣称每 `BACKUP_INTERVAL_SECONDS`
  （默认 900s）跑一次；`backup-loop.sh:10` 读它，但 `docker-compose.yml:621-633` 的 backup 服务 env **没有把该变量传进容器**
  ⇒ 改 .env 完全不生效（默认 900 只是脚本兜底，恰好掩盖了问题）。修法：compose 增加
  `BACKUP_INTERVAL_SECONDS: ${BACKUP_INTERVAL_SECONDS:-900}`（或删模板/README 承诺）。
- **P2-7 backup 入口双层循环**：`docker-compose.yml:617-620` 的 entrypoint 用 `while :; do backup-loop.sh; ...` 包了一个
  自身已是无限循环的脚本（`backup-loop.sh:18 while :`）——外层只会在脚本异常退出时触发，echo"备份守护退出，60s 后重启"
  有误导性且掩盖退出码；另外 backup 无 healthcheck，失败只能靠 pushgateway 指标/日志发现。建议去掉外层循环或用脚本自身守护 + healthcheck。
- **P2-8 监控版本一致性只锁 tag 不锁 digest**：`check-monitoring-version-alignment.mjs` 保证 promtool/amtool 与 compose 的**tag 一致**，
  但 compose 的运行镜像（prometheus:v3.13.0 / alertmanager:v0.34.1）未按 digest 固定，供应链可被同名 tag 替换（P2 供应链）。
- **P2-9 `.env.example` 的 admin 白名单默认值在 staging 模板里是 `false`**（:92），而 staging 按模板跑 prod profile（:14）——
  生产误用该模板会显式降档 R-13 的 fail-closed 默认。注释已有警示，但"默认值本身"不安全，建议模板拆 environment 或默认留空（由 profile 决定）。
- **P2-10 `.env` 本地漂移**：未跟踪的 `docker-v2/.env` 缺 29 个模板键（AI/OSS/SMS/PUSH/能力开关等），且 profile=dev（见 P1-3）；
  `docker-v2/.env.example` 与 `.env` 的键并集不一致（模板有 81 键、.env 48 键）。属本地环境问题，但 staging 证据引用它时必须注明。

### Docker / compose
- **P2-11 后端容器加固低于 k8s**：`docker-v2/docker-compose.yml:365-555` 的 backend 未配 `read_only`、`security_opt: no-new-privileges`、
  `cap_drop`（镜像 Dockerfile 已 `USER appuser`/uid 10001，运行用户不弱）。staging 可接受，但与 k8s 的安全面不一致，
  且 compose 是"唯一 staging 基线"，建议补齐。
- **P2-12 nginx `real_ip` 信任面偏宽，可伪造 XFF**：`docker-v2/nginx/nginx.conf:50-52` `set_real_ip_from 172.16.0.0/12`
  + `10.244.0.0/16` + `real_ip_header X-Forwarded-For`；注释虽写"按实际拓扑删改"，但本机/办公 LAN 客户端（10/8 或 172.16/12）
  或同网容器可自带 XFF 伪造 `$remote_addr`，绕过边缘 `limit_req` 与（staging 若开启的）admin IP 白名单。
  生产走 k8s ingress 不受此文件影响；staging 仍建议收窄到"仅前置 LB/代理"的精确网段。
- **P2-13 回调白名单文件用死键名**：`docker-v2/nginx/includes/callback-ip.inc:3` 写"按 `PAYMENT_CALLBACK_IP_WHITELIST` 填写"，
  实际部署键是 `PAYMENT_CALLBACK_IPS`（compose:501 / application.yml:286）。文件当前是 `deny all` 占位 ⇒ 所有回调 403
  （fail-closed 正确，但与 P1-3 的"staging 不覆盖 prod"叠加会让回调链路从未在 staging 被真实打通）。修法：改正键名并给出双处同源检查。

### K8s
- **P2-14 base ConfigMap 与 R-13 实现矛盾**：`k8s-v2/base/backend-configmap.yaml:41` 注释"V2 后端没有 IP 过滤器……别再往这里填值"，
  但 R-13 已落地 `CallbackIpAllowlistFilter` 并读 `feige.v2.payment.callback-ips`；overlays 都显式加了 `PAYMENT_CALLBACK_IPS`。
  base ConfigMap 本身没有该键（单独 apply base 时缺失）。注释与实现相反，属会误导后续维护者的文档 bug。
- **P2-15 镜像 tag 可变 + `IfNotPresent`**：`k8s-v2/base/backend-deployment.yaml:64-66`（`feige-v2-backend:v2.0.0` + IfNotPresent），
  overlays `newTag: v2.0.0-rc`（staging）/`v2.0.0`（production）；`verify-deploy.ps1:424-428` 只拦字面量 `:latest`，
  不拦可变 semver。节点已有同 tag 旧镜像时 `IfNotPresent` 会复用旧层；CI 推的又是浮动 `main`（ci-v2:289-292）。
  最终部署虽由 cd-v2 `kubectl set image ...@digest` 收口，但初始 apply 到 set-image 之间存在窗口。
  建议清单统一 digest 或 imagePullPolicy: Always + verify 拦可变 tag。
- **P2-16 无 imagePullSecrets**：`k8s-v2/base/backend-deployment.yaml`/`serviceaccount.yaml` 未声明 `imagePullSecrets`；
  GHCR 私有仓库拉取会 ImagePullBackOff（EXTERNAL-BLOCKERS §1.3 已登记为实现前置，属"清单未落"）。
- **P2-17 HPA 以 memory 为扩容判据**：`k8s-v2/base/backend-hpa.yaml` 同时用 CPU 70% + **memory 80%**；JVM 堆/Pod 内存用量
  不会随流量及时回落，容易把 HPA 顶到 max 且缩容滞后，资金链路副本稳定性受损。建议 memory 仅观测，扩容用 CPU/RPS/自定义指标。
- **P2-18 NetworkPolicy 出站依赖未强制落实的标签**：`k8s-v2/base/network-policy.yaml:47-65` 中间件放行用
  `namespaceSelector.matchLabels: feige.v2/tier: middleware`，但清单不负责创建/打标中间件命名空间；若安装时漏标，
  Pod 能起但 DB/MQ/Redis 全部不通（症状是 readiness DOWN，排查成本高）。DNS 只放行 kube-system，NodeLocal DNSCache/EKS
  等拓扑需额外规则。建议 README 的「中间件接线」写死该标签，并把标签检查加入部署后脚本。
- **P2-19 生产回调 Ingress 占位符会进 render**：`k8s-v2/overlays/production/callbacks-ingress.yaml:23`
  `whitelist-source-range: "REPLACE_ME_PAYMENT_CALLBACK_CIDRS"`；非 Strict 的自动路径可把它 apply 出去（见 P1-2）。
  应用层 `PAYMENT_CALLBACK_IPS=""` 仍是 403 fail-closed，所以不是"回调被放开"，而是入口配置带病上线的概率。
- **P2-20 alertmanager 默认起不来 / 抑制面过宽（两条合并）**：`docker-v2/monitoring/alertmanager.yml:26` `equal: []` 使
  `V2BackendReadinessFailing` 触发时抑制**所有** warning（包括备份/磁盘类）；同时 compose `alertmanager` 依赖
  `alertbridge: service_healthy`，默认未配钉钉 webhook 时 alertbridge 恒 unhealthy（只读观察：当前 alertmanager=Created），
  ⇒ staging 默认无 Alertmanager。属 fail-closed 设计，但 README 应把"staging 监控不完整"标成已知边界。
- **P2-21 Prometheus 无容量上限**：compose:676 仅 `--storage.tsdb.retention.time=30d`，无 `--storage.tsdb.retention.size`，
  30 天内指标增长可能写满磁盘，进而影响同机 MySQL/备份（RPO 前提被间接破坏）。

### CI / 脚本
- **P2-22 CI 供应链接线**：各 workflow 的 `uses:` 均按主版本 tag（`actions/checkout@v4`、`setup-node@v4`、`docker/*-action@v3/v5/v6` 等），
  未按 commit SHA 固定；`v2-image` 依赖链只有 `needs: v2-backend-unit`（ci-v2:273）——purity/frontend 红时仍会 build&push 镜像。
  建议 SHA 固定关键 action，`v2-image` needs 全部门禁。
- **P2-23 E2E 只在 PR 跑且路径只含 admin**：`e2e.yml:4` 只有 `pull_request`（无 push main）；合并后的 main 回归无 E2E 看守。
- **P2-24 ZAP 每日扫描依赖外部 secret，空值会每天红**：`zap-scan.yml:27` `target: ${{ secrets.ZAP_TARGET_URL }}`，
  未配置时 action 以空目标失败（非阻断设计已注明），但会产生长期红噪音，建议加 `if: vars/secrets 存在` 的前置判断。
- **P2-25 cd-v2 签核只落 artifact**：`cd-v2.yml:284-303` release-signoff 把 SIGNOFF 写到 workspace 的 `audit-evidence/releases/<run>`，
  只 upload-artifact（365 天），不落 Git/仓库；R-02 的"可追溯记录"依赖 artifact 保留期，且 `dry_run` 直接跳过签核。
- **P2-26 `v2-deploy-check` 只守 staging**：`v2-deploy-check.yml` 每日只跑 `verify-deploy -Environment staging`；
  production 清单严格校验仍靠人工（R-17 观察期设计，但 CI 侧的 prod 漂移无看守）。
- **P2-27 `verify-deploy.ps1` 残留旧键/旧注释**：`:448-458` 仍按 V1 键 `PAYMENT_CALLBACK_IP_WHITELIST` 做正则并只出 INFO；
  `:450` 注释写 `server.forward-headers-strategy=framework`（实际已是 `native`，R-07）。属死代码/错误注释，建议删除旧块。
- **P2-28 `mvn-lock.ps1` 检查-加锁非原子**：`Get-RunningMaven` 扫描与 `New-Item LockDir` 之间存在窗口；两个并发包装器可能都通过扫描，
  后者在加锁时抛错（安全失败，不会同时跑），但错误信息用户需手动重试；建议用文件锁/重试循环。

---

## 4. 已验证"不是 bug"的疑点（避免下轮重复排查）

- 迁移 V/U 一对一、V1..V95 连续、无游离散文、无 BOM（门禁 EXIT=0）；`DROP TABLE/TRUNCATE/DELETE 无 WHERE` 为 0。
- `docker compose config`（含 `.env.example` 占位值）可渲染；kustomize staging/production 均可渲染。
- 35 个 YAML 文件 parse 全通过（含多文档）；4 个 .ps1 解析 + BOM 全通过；32 个 .mjs `node --check` 通过；6 个 .sh `sh -n` 通过。
- k8s 4 条 `V2Gate*` 规则与 docker-v2 `v2-alerts.yml` 的对应告警表达式逐条比对：语义一致（仅 `sum()`/`max()` 包装与命名差异），
  **未发现阈值漂移**；两侧不一致属"改名/包装"风险，暂不列 P1。
- `.env`/`docker-v2/nginx/ssl/*.pem`/`.env.development`/`.env.production` 均为 **.gitignore 忽略的未跟踪本地文件**
  （`git status --ignored` 显示 `!!`；`git ls-files` 无它们），**未发现提交进 Git 的明文凭据**；
  根 `.env.production` 只含前端 `VITE_API_BASE/WX_APPID` 类非敏感构建变量。
- `alertmanager.yml` webhook 指向内网 alertbridge，无外部 token；`rabbitmq/render-users-definition.sh` 有属主/回读断言，无明文凭据入库。

## 5. 边界与未验证项

1. 只读审计：**未运行 Maven/测试、未连接真实 MySQL/对象存储/K8s 集群、未执行 compose up/apply/rm**；运行时结论（如迁移锁窗口、
   HPA 行为、guard 拒绝启动）来自静态代码+配置推理，未做真实压测/启动复现。
2. 未覆盖并行会话 WIP 的 Jooq/Trade/secondhand 文件；V95 为已跟踪迁移（`git ls-files` 命中），但属资金 P1 修复在飞窗口，
   其语义正确性以对应任务证据为准，本报告仅审"迁移窗口/回滚风险"。
3. 本报告 P0=0 不等于"无风险"：P1-2/P1-3 是发布链路/证据完整性问题，未上线前不会造成生产数据事故，但会让"自动发布可用"
   与"staging 等价 prod"两个声明不成立。

## 6. 已在 EXTERNAL-BLOCKERS 登记、本报告不重复计数的项

- CI 推送镜像名 `ghcr.io/<repo>/v2-backend` 与 k8s 清单 `ghcr.io/feige/feige-campus-v2-backend` 不一致 → 直接 apply 会 ImagePullBackOff
  （`docs/operations/V2-EXTERNAL-BLOCKERS.md:69-71`，本审计复核仍成立）。
- 集群无 `imagePullSecrets`（同文件 :127-128）。
- production 支付回调 CIDR / 进程环境注入等外部凭据未提供（同文件 §1.3/§1.4；`verify-deploy -Environment production` 的 FAIL 属预期阻断）。
