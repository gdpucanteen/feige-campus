# 2026-10-20 权威审计整改台账（Lead 汇总）

对基：`audit-report/report-source.md`（11 单元并行只读审计，审计基线 HEAD `2962adcd`）。
当前仓库 HEAD 已推进到 **`3461f5e8`**（2026-10-20 16:07，并行会话连续提交：治理固化/依赖 CVE/限流档位/
死信告警/私信敏感词/cd-v2 骨架/MinIO 备份演练等）；本台账其余代码/脚本/测试修复仍在**未提交工作树**
（2026-10-20 16:29 统计 230 项改动）。

**证据边界**：本台账只登记"仓库内可验证的整改"。Docker 集成、真实支付/通知/对象存储、
k8s 集群、生产 HA、人工签核未实测项一律按**未验证/BLOCKED**登记，不得用单测或静态门禁替代。
工作区绿 ≠ 提交态绿：除并行会话提交的 `ec86f014`（治理固化）外，本台账所述修复均未由本会话提交 git。

**最终汇总报告**（结论、逐项状态、验证读数、仍不可闭环清单、复现命令）：
[`FINAL-REPORT.md`](FINAL-REPORT.md)。

## 状态总览

| 编号 | 风险 | 优先级 | 状态 | 证据/说明 |
|---|---|---|---|---|
| R-01 | 发布流水线断裂（CI 无构建/部署/审批） | P0 | **半闭环（构建已落库 + 部署/审批骨架已加，均未在集群执行）** | 构建半截：HEAD `bf3f92f` 的 ci-v2 `v2-image` build+push GHCR job。部署/审批半截：新增 `.github/workflows/cd-v2.yml`——仅 `workflow_dispatch`、job 级 `if: vars.V2_DEPLOY_ENABLED == 'true'` 默认关闭、`environment: staging/production` 承接 required reviewers、image_digest 必填、verify-deploy → kustomize → server dry-run → apply → set image digest → rollout → artifact；文件头与文档明确"从未在 GitHub runner 执行、无集群/kubeconfig 时 job 不运行"。未闭环：真实集群 apply/rollout/审批（BLOCKED_EXTERNAL，见 `docs/operations/V2-EXTERNAL-BLOCKERS.md §1`）。 |
| R-02 | 发布签核表全空白 | P0 | **BLOCKED（人工）** | 五角色签核属人事确认，AI 不得代签；`V2-RELEASE-CHECKLIST.md §10` 模板已由文档线保留。 |
| R-03 | 数据层生产 HA 无清单/无证据 | P0 | **已登记，未闭环** | `docs/architecture-v2/RPO-RTO.md §3.1` 新增 HA-1~HA-5 待决表+验收命令；`k8s-v2/README.md §5` 显式声明无证据。需外部中间件/集群，BLOCKED_EXTERNAL。 |
| R-04 | 跨故障域备份镜像无上传工具 | P0 | **镜像+S3+失败语义+自动化回归通过；真实云桶/跨故障域未接** | ① Dockerfile 实测构建不通过 → 修复后 build 成功，本地 rclone backend 上传+读回通过（148/148 表、`upload_state=ok`）；② `rclone serve s3` S3 协议实测：exit 0、上传+读回 sha256 五方一致、`upload_state=ok`；③ 失败路径发现并修复真缺陷（原 exit=5 且无 manifest）→ 上传失败统一 `failed`+manifest+exit 3；④ **新增自动化回归** `scripts/v2/backup-v2-selftest.sh`：用临时 PATH 命令桩真实执行 backup-v2.sh 四场景（success=ok / upload-fail=failed+exit3 / mismatch=exit3 / skipped=exit3），**30 条断言 PASS**，已接入 ci-v2 v2-purity（仅依赖 POSIX sh）；⑤ **失败检测提速**：两条上传命令 `&&` 短路 + rclone `--retries 2 --low-level-retries 3`（可环境变量覆盖），真实不可达端点从 22m38s → **13.6s**，成功路径 1.3s 无回归。**真实云厂商桶/跨区域/版本化/WORM/独立恢复凭据仍属外部未验证**。证据：`20261020-r04-backup-image/`、`20261020-r04-object-storage/`、`20261020-r04-failure-path/`（含 `selftest/`、`selftest/retry-tuning/`）。 |
| R-05 | 外部能力（支付/通知/OSS/k8s）零实证 | P0 | **BLOCKED_EXTERNAL** | 无 staging 凭据/回调公网 URL/对象存储/kubeconfig；closure 复跑明确标 `payment-sandbox`、`product-acceptance`、`alert-delivery` blocked。 |
| R-06 | 集成测试证据缺失/并发互踩 | P0 | **已闭环（隔离副本 + 共享树双重复跑全绿）** | ① 隔离副本（不干扰 PID 3952）：`mvn -Pintegration test` **BUILD SUCCESS**（20:51），**61 IT/284 tests/0/0/0**，CI 同参数 assert **EXIT=0**；② **共享工作树 `-Pintegration clean test`**：**BUILD SUCCESS**（21:01），assert-surefire **EXIT=0**：**61 报告/285 tests/0/0/0**，新增 XFF/限流 E2E 在轮内执行；R-16 阈值 0.55 同时通过（实测 61.45%）。证据：`audit-evidence/20261020-r06-r16-integration/`、`audit-evidence/20261020-shared-tree-integration/`。**仍缺 GitHub Actions 提交态绿证据**（需真实 runner）。 |
| R-07 | k8s overlay TRUSTED_PROXY 幽灵注入 | P1 | **已修复** | 两 overlay 删除幽灵键并改注释；`kubectl kustomize` staging/production exit 0，渲染产物 0 命中；`verify-deploy staging` PASS 62/FAIL 0。证据：`audit-evidence/20261020-r07-trusted-proxy-cleanup/`。 |
| R-08 | closure 证据漂移（10-06 后未复跑） | P1 | **已复跑并归档** | 本会话以当前 HEAD 跑 `run-closure-gates.mjs`：`contract-sync`/`metric-emission`/`recovery-drill` PASS（恢复演练 V95 95 迁移/133 表，D1–D4 全断言），`strict-config` FAIL（本 shell 未注入 21 个生产变量）、外部 3 门 blocked → 总体 **FAIL/BLOCKED**，即 release gate 仍 NO-GO。证据：`audit-evidence/closure/20261020-r08-rerun/`（含 README 读法）。 |
| R-09 | staging 共享凭据仅本机文件保护 | P1 | **BLOCKED（人工）** | 需凭据轮换/平台侧吊销，仓库内无法完成；`.env` 本地化与 R-10 门禁为前置。 |
| R-10 | env/settings "已跟踪 vs .gitignore" 矛盾 | P1 | **已修复并已提交（HEAD `ec86f014`）** | 5 个本地 env/settings 已从 git 跟踪移除（根 3 + `apps/admin/.env.production`），本地文件保留；`.gitignore` 增 `**/.env`、`.env.local`、`.mvn-lock/`；新增 `check-env-tracking.mjs`（11 项 selftest），**已接入 ci-v2 v2-purity（正常+selftest 两步）**，gate-runtime 的 manual-only 豁免已摘除。证据：`audit-evidence/20261020-r10-r22-env-lock/`。 |
| R-11 | 根目录历史报告无历史标注 | P1 | **已修复** | 9 份根报告迁入 `audit-findings/` 并加首行历史横幅；`docs/README.md §4` 建索引（与并行会话协同）。 |
| R-12 | 小程序 i18n 零覆盖（66/70 页硬编码） | P1 | **已结案：.vue 模板/脚本中文清零（仅 3 条协议/数据例外）** | 框架 `v2/i18n` + 四语言 **1826 键**（`mini.tpl.*` 1099 键）；`src/v2` 40 个 .vue 全接入、页面目录 `.ts` 零中文（零债务门禁）；**模板段 523→0**，**脚本代码级 903→3**（仅 errand-order 两条协议正则 + listing-publish 中文分类数据值，逐条登记）；头像首字回退已迁 `mini.tpl.avatar-fallback*`（zh 渲染逐字不变）；mini 全量 **1454 tests / 99 文件绿**、vue-tsc 通过、i18n 8 门禁绿（参数比对 **17412 键**）。例外：`.config.ts` 25 个平台编译期标题、非页面 `.ts` 53 行内部报障（维持取舍）；backlog 仅 en 母语审校/ja 母语翻译。证据：`remaining-hardcoded.md`（R-12 结案版）、`audit-evidence/20261020-frontend-postfix/i18n-batch{8,9,10}-verify.log`、`audit-evidence/20261022-final-clean-verification/frontend-final-verify.log`。 |
| R-13 | 安全加固组（CSP/回调白名单/Admin 白名单空表） | P1 | **代码+部署接线+运行时实测通过；k8s ingress 白名单清单已接线（真实 CIDR 外部待注入）** | 应用层回调 IP 白名单 fail-closed（6 测）、Admin 白名单空表 prod 启动拒绝（4+2 测）、CSP-Report-Only（nginx -t + 实容器 curl）；部署侧 compose/.env.example/k8s overlays/verify-deploy/checklist 全接线（staging PASS 62/FAIL 0）。**运行时实测（隔离 MySQL→V95 + 本地 jar）**：A 空表+required=true → exit 1 拒绝启动；B 播种合法行后 → 启动成功；C1 空回调白名单 → 403 ACCESS_DENIED；C2 127.0.0.1/32 → 过滤器放行（微信未启用故处理器 503 CAPABILITY_NOT_CONFIGURED，非 403）；C3 10.0.0.0/8 不命中 → 403。运行时还发现并修复两处可操作性文案缺陷（启动失败示例 SQL 缺 `id` 列、未提示 id 必须是 UUIDv7 而非 MySQL 8.4 `UUID()` v1），6/6 绿。**2026-10-22 追加**：新增 `k8s-v2/overlays/production/callbacks-ingress.yaml`（独立 Ingress `feige-v2-callbacks`，同 host 只承载 `/api/v2/callbacks`，`whitelist-source-range` 占位真实 CIDR）+ production kustomization 接线；`verify-deploy.ps1` 新增 **R-13b** 判据（占位/缺注解/全站路径 FAIL；正例临时注入 `203.0.113.0/24` PASS、负例恢复占位 FAIL；staging 仍 PASS 62）。**真实渠道 CIDR 注入、真集群 ingress 生效与真实客户端 IP 链仍需外部执行**。证据：`audit-evidence/20261020-r13-runtime/`、`...-hardening/`、`...-deployment-wiring/`、`audit-evidence/20261022-r13-callback-ingress/`。 |
| R-14 | 上帝类（ErrandApplicationService 1472 行等 4 处） | P2 | **已结案：五刀完成（四类上帝类 + 管理端 Controller，门面委托范式；规范化项列可选 backlog）** | 2026-10-22：① `TradeApplicationService` 1219→**473 行**（读模型 `SecondhandListingReadService` + 写路径 `SecondhandOrderService`/`SecondhandArbitrationService`，22 门面委托，事务边界留门面，public 签名 51=51 零差异）；② `ErrandApplicationService` 1624→**618 行**（五簇 + `ErrandServiceSupport`，35 门面委托，113 成员等价检查 0 差异）；③ `V2AdminErrandController` 1276 行删除→4 个控制器（27 端点逐字段 diff 空，web 912 tests 不变）；④ `IdentityApplicationService` 1175→**461 行**（4 新类，public 47=47 零差异，identity 152/0/0/0；唯一事务边界 `register` 留门面）。全部 `-Pci verify`/ArchUnit 16/16/V2 门禁绿；**重构后 `-Pintegration clean test` BUILD SUCCESS（23:44，61 IT/285 tests/0/0/0，assert-surefire EXIT=0）**。可选 backlog：新服务提 Spring Bean/迁调用方、record 迁移窗口、逐簇回放（决策文档结案建议已登记）。证据：`audit-evidence/20261022-r14-{trade-read-split,trade-write-split,errand-split,admin-errand-controller-split,identity-split}/`、`20261022-r14-wave-verification/`。 |
| R-15 | 小程序无状态库 | P2 | **已结案：三刀 + 收尾完成（session/locale/draft store + 全页面登录态收口）** | 2026-10-22：① 离线引入 `pinia@4.0.2`，`v2/stores/{pinia,locale,session}.ts`（locale 以 i18n ref 单一状态源；session 只内存态、无第二套 token 存储）；② `draft.ts` 独占既有两个 draft key（不新增 key/不双写），publish 草稿全部改经 store；③ token 生命周期 `onTokensLifecycle(saved/cleared)`（只在既有 token store 内部发，只写三个既有 key），登录三分支/401 刷新/登出/失效同步 session；④ 收尾：chat 页登录态改只读 session（WS 子协议仍用既有 token），auth 的 `me()` 结果回填 `session.viewer`（零额外请求、失败不阻断登录），全仓复查**无页面/共享 Vue 组件在 store 外直接判断登录态**；lowcode transports 同步谓词登记无需迁移。mini **103 files / 1477 tests**、vue-tsc、i18n 8 门禁、check:bugs 全绿。可选 backlog：draftStore 第二消费方（待发布预览页）、lowcode 注入式改造、viewer 跨设备缓存策略。证据：`audit-evidence/20261022-r15-pinia-{first,second,third,final}/`。 |
| R-16 | 后端 JaCoCo 无 check 阈值 | P2 | **已闭环（正/负例实跑）** | 初版隔离实测暴露两缺陷并已修：① check execution 被子模块继承，modules 1–10 空 exec 判 0% → `feige-kernel BUILD FAILURE`；修复：父 pom `v2.coverage.module.skip=true` 默认跳过、仅 `feige-bootstrap` 覆盖 false。② 基线 81.4% 不可复现；干净复跑实测 bootstrap INSTRUCTION **61.45%**（6412/4022），阈值按实测−6.45pp 定为 **0.55**。正例 `-DskipTests` **BUILD SUCCESS**、负例 `0.99` **BUILD FAILURE**（0.61<0.99，有牙）。证据：`audit-evidence/20261020-r06-r16-integration/`。 |
| R-17 | verify-deploy 未接 CI | P2 | **已接入（观察期）** | 新增 `.github/workflows/v2-deploy-check.yml`：每日 UTC 02:00 + 手动触发，`windows-latest`（verify-deploy 用 Windows 路径，ubuntu 读不到清单），action 装 kubectl 走真实 kustomize；先做 .ps1 解析预检（守 BOM 约束）再跑 staging，产物上传 artifact。首次 GitHub 运行未发生（本机 YAML parse/静态回退 PASS 60/0），按 workflow 注释"连续 3 次绿后再评估转 PR 阻塞"。 |
| R-18 | promtool/amtool 镜像版本漂移 | P2 | **已对齐 + 防漂移门禁已接线（runner 待验证）** | ① `ci-v2.yml` 5 处校验镜像对齐运行版本（prometheus v3.13.0 ×4、alertmanager v0.34.1 ×1），旧 tag 0 残留；② **建议 B 落地**：新增 `scripts/v2/check-monitoring-version-alignment.mjs`（4 组 selftest：对齐/漂移/半升级/缺失），接入 ci-v2 v2-purity，check-gate-runtime 0 problems；Prettier/gate-runtime 绿。运行版本镜像此前已实测全部校验对象通过。证据：`audit-evidence/20261020-r18-ci-alignment/`。**GitHub runner 上真实拉取/执行未发生**。 |
| R-19 | 22 指标无发射点 | P2 | **核验为陈旧结论（无需改代码）** | 6 条发布门禁指标均已有 Micrometer 发射点（`MicrometerV2Metrics.java:35/39/47/51` + outbox/dead-letter gauge/counter，`git log -S` 追溯到 baseline `0d014571`）；`check-metric-emission` 74/51/22 与基线逐名一致 exit 0、`check-metrics-contract` exit 0。剩余 18 个 Java 缺口+6 个外源名非发布门禁点名项，超出 R-19 范围；未改基线（改基线需同步 OBSERVABILITY §7 双向绑定）。 |
| R-20 | V59 破坏性删列回滚丢明文 | P2 | **已登记（文档）** | `V2-RELEASE-CHECKLIST.md §3.2` 新增"已知不可逆迁移"：V59 删 `wechat_binding.phone` 明文、U59 仅恢复列结构不可恢复数据；并固定今后破坏性 DDL 的"先加后删"规则。 |
| R-21 | docs 行号级引用漂移 | P2 | **已修复** | 3 类行号 + `w8/gates.txt` 失效引用改正；文档线验证链接 48/48。 |
| R-22 | 本机并发 Maven 互踩 | P2 | **已修复（SOP+脚本）** | `scripts/v2/mvn-lock.ps1`（BOM 校验、-Status、拒绝并发 PID、过期锁清理）+ `.mvn-lock/` ignore + scripts README；实测在 PID 3952 运行时正确拒绝。证据：`audit-evidence/20261020-r10-r22-env-lock/`。 |
| R-23 | AGENTS "BigDecimal" 表述失真 | P3 | **已修复** | AGENTS.md 改为 Money(long minor)/BigDecimal 仅 I/O 边界（并行会话+文档线复核）。 |
| R-24 | README/契约统计陈旧 | P3 | **已修复** | `packages/api-contract/README.md` 按现读 253 路径/313 操作/436 用例/91 文件/112 校验刷新。 |
| R-25 | 迁移无显式 CHARSET/COLLATE | P3 | **已登记** | `V2-RELEASE-CHECKLIST.md §3.2` 增"字符集/排序规则属于环境就绪检查"：生产须显式钉 `utf8mb4` 且 collation 与 staging 一致，附 `@@character_set_server`/`TABLES.TABLE_COLLATION` 留证 SQL；无代码改动（V2 迁移依赖库级默认）。 |
| R-26 | docker/ 空壳残留与 AGENTS 断言不符 | P3 | **部分修复** | AGENTS.md 增"本机未跟踪残留（docker/ 空壳、monitoring/.env 模板）可手动清理"；删除操作被审批策略拒绝，未执行。 |
| R-27 | 根 .env 误导 + admin 无压缩 + echarts 超线 | P3 | **已修复（chunk 优化；.env 误导项并入 R-10 本地化处理）** | `apps/admin/vite.config.ts` 用 manualChunks 按子域拆 ECharts（无新增依赖）：最大 JS chunk 559.80→371.68 kB（-33.6%）、gzip 190.91→128.36 kB，`chunkSizeWarningLimit` 从 550 收回默认 500，构建零警告；根 `.env.development/.env.production` 已在 R-10 解除跟踪（本地模板保留），VITE_API_BASE/TARO_APP_* 不被 V2 消费的说明见 CONFIGURATION。 |
| R-28 | 告警送达证据 BLOCKED 无原始输出 | P3 | **部分补强** | closure `alert-delivery` 本轮实跑（替身 sink 4 项断言全绿、真实 IM 未接 → BLOCKED_EXTERNAL），原始输出在 `closure/20261020-r08-rerun/alert-delivery/`。 |
| R-29 | 手册快照过期 + 4 文档未入索引 | P3 | **已修复** | 4 份现行文档入 `docs/README.md`；RECOVERY-DRILL 加时效说明；CHECKLIST 快照 banner。 |
| R-30 | ZAP 注释 V1 残留 + 失败不阻断 | P3 | **已修复** | `zap-scan.yml` 改 V2 路径 + 显式豁免/非发布证据说明（行为未改）。 |
| R-31 | **新发现**：CI 静态档 `-Pci verify` SpotBugs 红（30 个 Medium/High，6 模块 + 并行提交新增 1 个） | P1 | **已修复并验证** | 代码修复为主（CaptchaService 复用 SecureRandom、6 个 record 防御性拷贝、2 处死赋值、1 处派生表字段 NPE 守卫；并行 R-56 提交遗留的 `JooqAuthorQueryAdapter` `UC_USELESS_OBJECT` 死值也已删），2 处豁免逐类登记（Spring 单例端口/构造校验）；在 HEAD `3461f5e8` + 工作树复跑 `mvn -Pci verify -DskipTests` **BUILD SUCCESS（12 模块）**、`mvn test` **BUILD SUCCESS**。证据：`audit-evidence/20261020-spotbugs-ci-fixes/`、`audit-evidence/20261020-final-verification-head-3461f5e8/`。审计未覆盖此项，属执行 CI 静态档时新发现。 |
| R-32 | **新发现（上线前审查）**：BUG-4 文案基线存 Windows 绝对路径，换 worktree/CI(ubuntu) 必然红 | P1 | **已修复并验证** | `bug4-baseline.json` 旧 `perFile` 键为 `C:\Users\...`；`summarize`/`findRegressions` 的键空间随路径变化，导致异路径/CI 全量误报"基线失效"。修复：新增 `repoRelative()`（仓库根相对 + 正斜杠）、基线键与 scanned 统一相对键、重生成基线（12 文件/ui=151/other=0）；主工作树与**异路径 worktree** 双验证 `check-hardcoded-ui-text` 与 `check-frontend-bugs` 均 EXIT=0。证据：`audit-evidence/20261022-bug4-portable-baseline/`。 |
| R-33 | **新发现（上线前审查）**：前端生产依赖 18 漏洞（2 critical/8 high），CI 无审计步骤 | P1 | **已修复（critical 归零），1 个无补丁 high 登记** | `pnpm.overrides` 修复 proxy-addr/shell-quote（critical）、compression/follow-redirects/launch-editor/source-map-js/vite/@vue/server-renderer（high）、joi（moderate）：`pnpm audit --prod` **18→1（仅 braces high）**、`--audit-level=critical` exit 0；CI v2-frontend 新增 critical 审计步骤。braces（GHSA-vfj7-8cjw-p6xm / CVE-2026-93687，`<=3.0.3` 无 patched 版本，构建链）已登记跟踪；依赖覆盖后 mini 103/1477 tests、admin build、mini weapp build、i18n 8 门禁、check:bugs 全绿。证据：`audit-evidence/20261022-security-audit/`。 |
| R-34 | **新发现（穷尽 bug hunt）**：CD-V2 preflight 缺依赖、k8s 自动发布无严格模式、备份死旋钮/文档漂移、CI 镜像门禁依赖不足 | P1 | **主要项已修复** | ① cd-v2 preflight 加 pnpm setup/install（此前 `yaml` import 必红、deploy 永久阻塞）；② verify-deploy 新增 `-SkipProcessEnv`、cd-v2 k8s 路径改 `-SkipDocker -SkipProcessEnv -Strict`（staging PASS；production 仅剩外部占位 FAIL，不再 compose env 误报）；③ `BACKUP_INTERVAL_SECONDS` 传入容器 + 去 backup 双层循环 + README/compose 的 rclone 过期说明纠正；④ nginx callback-ip 死键名、k8s base 过期注释、verify-deploy V1 死键块清理；⑤ `v2-image` needs 改为 purity/unit/frontend 全绿；⑥ `security:audit` 阈值对齐 CI。证据：`audit-evidence/20261022-bug-hunt/fixes/data-config-P1.md`、`data-config.md`（剩余 P2 跟踪）。 |
| R-35 | **新发现（穷尽 bug hunt 五面只读）**：P0 公开退款可退已放款担保单（资损）+ P1 资金重复受理竞态/身份多写非事务/私信跨租户/管理面 IP 白名单 fail-open/前端抽屉竞态等 | **P0/P1** | **主要项已修复；残余 P1/P2 已登记** | SEC-P0-1：公开退款拒绝 `PLATFORM_ESCROW`/担保 bizType（409，资金不走 pooled escrow 双付）；BUG-01：V96 live 唯一键 + 1062→409 + 幂等键释放 + 真库并发（8/8）；BUG-02：身份封禁/重置/改密/注销/登出/refresh 多写事务化（identity 162 tests，含故障注入）；SEC-P1-3：私信 sendIn 租户闸（WS 帧复验登记为残余）；SEC-P2-2：Admin IP 白名单 fail-closed + 删最后一条 409；前端 P1-2 正文抽屉请求代次、P2-1 postMessage origin/source 校验；契约覆盖下限 110→289（防丢 179 条假绿）；R-34 发布链路修复。证据：`audit-evidence/20261022-bug-hunt/`（五份报告 + fixes/）。**未修/待决策**：管理端资金强动作 MFA/审批单校验、跨校 viewScope 写路径、WS 帧账号/租户复验、PII reveal 审计端点、24 条契约豁免含产品未接入、证据 7 天规则无执行、cd-v2 切换编排未接 blue-green（详见各报告）。 |
| R-36 | **新发现（穷尽 bug hunt · 文档/契约/发布闸门）**：契约覆盖下限滞后、cd-v2 无切换编排前置、FINAL/台账过期数字、文档版本/计数漂移 | P1/P2 | **可仓库内闭环项已修；DC-04/05 登记** | ① `BACKEND_COVERAGE_MINIMUM` 110→289（现读 289/289，只许上调）；② cd-v2 production 增加 `V2_PRODUCTION_SWITCH_APPROVED` 人工 blue-green 前置，release-signoff 改为"待签模板不替代人工签核"；③ FINAL-REPORT HEAD/工作树/mini 测试数/i18n 键数/R-14R-15 状态统一；④ 契约 README 错误码 91→92/事件 28→36、mini AGENTS Taro 4.2→4.3/21→15 页/i18n 现状、CHECKLIST 门禁 8→14/迁移 95→96/E 段 6→3。证据：`audit-evidence/20261022-bug-hunt/fixes/docs-contract-P1.md`。**保留**：24 条契约豁免（产品未接入）、证据 7 天规则无执行、blue-green 全自动编排需真实集群。 |

## 本轮门禁与验证读数

- 最终门禁电池（2026-10-20 15:00，14 道：原 12 道 + 监控版本一致性门禁/自证）：**14/14 EXIT=0**，
  `audit-evidence/20261020-final-gates/gates-battery-20261020-150020.log`（HEAD 行已记录 `ec86f014`）。
- 共享树 CI 静态档：`mvn -B -ntp -Pci verify -DskipTests` **BUILD SUCCESS**（12 模块，1:06）；
  全量单元测试 `mvn -B -ntp test` **BUILD SUCCESS**（1:39）——`audit-evidence/20261020-spotbugs-ci-fixes/`。
- `verify-deploy.ps1 -Environment staging`：**PASS 62 / FAIL 0 / INFO 1**（含 R-07/R-13 部署接线判据；08:53/09:25 复跑同结果）。
- R-18：`ci-v2.yml` 监控校验镜像已对齐运行版本（prometheus v3.13.0 ×4、alertmanager v0.34.1 ×1），
  旧 tag 0 残留；**建议 B 门禁已接线**（`check-monitoring-version-alignment.mjs` + 4 组 selftest，
  check-gate-runtime 绿）；Prettier 绿（`audit-evidence/20261020-r18-ci-alignment/`）。
- **R-31 新发现（CI 静态档红）**：`mvn -B -ntp -Pci verify -DskipTests` 在 HEAD 为红（30 个 SpotBugs，
  6 模块）；已修代码（CaptchaService SecureRandom、6 个 record 防御性拷贝、死赋值、NPE 守卫）+ 2 处逐类豁免，
  当前工作树 **12 模块 BUILD SUCCESS**（`audit-evidence/20261020-spotbugs-ci-fixes/`）。
- **外部阻断项人工执行手册**：`docs/operations/V2-EXTERNAL-BLOCKERS.md`（834 行）覆盖 R-01/02/03/04/05/09/R-13 的现状/前置/命令/验收判据/证据归档/回填方式；`V2-RELEASE-CHECKLIST` 3 处指针已加；执行后按手册 §0.3 回填本台账。
- `verify-deploy.ps1 -Environment production`：PASS 62 / FAIL 1（仅"本 shell 未注入生产环境变量"，非清单缺陷）。
- closure 复跑：recovery-drill PASS（V95/95 迁移、133 表、D1–D4）；contract/metric emission PASS；
  strict-config FAIL（生产变量未注入）；payment/product/alert 外部 blocked（`closure/20261020-r08-rerun/`）。
- R-06 隔离复跑：`-Pintegration test` **BUILD SUCCESS**（61 IT 报告 / 284 tests / 0 failures / 0 errors / 0 skipped），
  CI 同参数 `assert-surefire-ran` **EXIT=0**（R1–R7 全生效）；`audit-evidence/20261020-r06-r16-integration/`。
- R-06 共享树整轮：`mvn -Pintegration clean test` **BUILD SUCCESS**（21:01），assert-surefire **EXIT=0**：
  **61 报告 / 285 tests / 0/0/0**，R1/R3/R5/R6/R7 生效；R-16 覆盖率 61.45% > 0.55（`20261020-shared-tree-integration/`）。
- R-04 备份脚本自动化回归：`bash scripts/v2/backup-v2-selftest.sh` **exit 0，30 条断言 PASS**（success/upload-fail/mismatch/skipped），
  已接入 ci-v2 v2-purity（`20261020-r04-failure-path/selftest/`）。
- R-12 第七批：模板段 **523→262 行**、语言包 **745 键**、mini **1454 tests**、i18n 8 门禁绿。
- **共享工作树单元面**（PID 3952 退出后，`mvn-lock` 串行）：`mvn clean test` **BUILD SUCCESS**（2:16），
  `assert-surefire` **EXIT=0**：11 模块 / 393 报告 / **3206 tests / 0 failures / 0 errors / 0 skipped**
  （R1/R2/R3/R4/R6 生效）；新增 `XffTrustChainConfigTest` 2/2 通过（native + nginx 覆写防回退）——
  `audit-evidence/20261020-shared-tree-verification/`。
- **10-18 第二轮复验矩阵**（17 行）：初始 A 12 / B 5 / C 0；XFF 已由配置形状测试 + 真进程 E2E
  （`V2RateLimitE2EIT`：伪造 XFF 不能换桶）上调为 A；限流运行态 429 已由同一 IT 实测；k8s 幽灵键
  "HEAD 未固化、工作树已清"已登记——`audit-evidence/20261020-second-round-verification/README.md`、
  `audit-evidence/20261020-rate-limit-xff-runtime/`。
- 前端三项修复后组件级实跑证据：admin 登录日志三态 4/4、策略页 dirty+GET 5/5、SSE 401 4/4；
  mini 全量 1442 tests、i18n 8 门禁——`audit-evidence/20261020-frontend-postfix/`。
- R-16 覆盖率闸：bootstrap 实测 **61.45%**，阈值 0.55 正例 **BUILD SUCCESS**、负例（0.99）**BUILD FAILURE**。
- R-04 备份镜像：`docker build` 成功（修复两个构建 bug）、真跑 backup-v2.sh：148/148 表、254260B、
  rclone 上传+读回 sha256 三方一致、`upload_state=ok`、exit 0（rclone local backend）；
  另用 `rclone serve s3` 端点实测 `s3://` 协议上传+独立复算 sha256 五方一致、`upload_state=ok`（`20261020-r04-object-storage/`）。
- R-04 失败路径：不可达端点原为 exit=5/无 manifest → 修复后 **exit 3 + manifest `upload_state=failed` + 日志"不计为可用备份"**；
  成功/失败/未配置三路径复测 0/3/3 + `ok/failed/skipped`，失败轮不推 last_success（`20261020-r04-failure-path/`）。
- R-13 定向测试：web 34/34、bootstrap 6/6、yml 绑定 17/17（security-audit-2 执行并留日志）。
- R-13 运行时（隔离 MySQL 迁移至 V95 + 本地 jar）：空表白名单 exit 1 拒绝启动 / 播种后启动成功 /
  回调空白名单 403、命中 127.0.0.1 放行（handler 503 CAPABILITY_NOT_CONFIGURED）、不命中 403（`audit-evidence/20261020-r13-runtime/`）。
  运行后发现的两处播种文案缺陷已修（id 列 + UUIDv7 要求），隔离副本单测 6/6 绿（`.../r13-runtime/followup-fix/`）。
- 小程序 i18n（第四批后）：**34 个 .vue（29 页面+5 共享/渲染组件）**、四语言 **442 键**、mini 全量 **1435 tests 绿**、
  vue-tsc 通过；i18n 聚合门禁 8 项全绿（含 mini：插值参数比对 13260 键）。
- R-27 admin 构建：ECharts 拆分后最大 chunk 559.80→371.68 kB（-33.6%）、零 chunk-size 警告。

## 未闭环/受限清单（不得在发布材料中省略）

1. **P0 未闭环**：R-01 部署/审批半截（无目标集群与凭据）、R-02 签核（人工）、R-03 数据层生产 HA（无证据，已登记 HA-1~HA-5）、R-05 外部能力（真实支付/通知/OSS/k8s 零实证）。
2. **R-04** 镜像 + 本地 rclone backend + `rclone serve s3` S3 协议链路已实测，但真实云厂商桶/跨区域/版本化/WORM/独立恢复凭据未接（同主机替身不构成跨故障域）。
3. **R-06/R-16 已闭环**（隔离副本集成复跑、共享树单元面 3206 tests、共享树集成泳道 285 IT tests/0/0/0、
   覆盖率阈值 0.55 通过）。**唯一仍缺的是 GitHub Actions 提交态绿证据**（仓库内无法伪造；workflow 已存在，
   需真实 runner 跑）。
4. **R-13 剩余部署项**：应用层三条运行时链路已实测通过（隔离 DB/jar，非 staging）；**k8s ingress 源 IP 白名单注解仍未接线**（应用层是当前唯一收口）；`docker-v2/nginx/includes/callback-ip.inc` 仍 `deny all`，部署时须填与 `PAYMENT_CALLBACK_IPS` 同源 CIDR。
5. **R-12** 按审计口径已达成且超出（框架 + 全部页面文件接入 + mini 进全部 i18n 门禁）；剩余 36 个 .vue 中 34 个为 ≤1 行中文纯展示组件（LowcodeNode 最大 13 行）+ 已迁页内 1610 行脚本级 toast/枚举词表，已登记第五批；ja-JP 仍英文占位待母语审校。
6. **R-14/R-15（P2）**：上帝类拆分与小程序 Pinia 状态库属结构性重构，本轮未做（风险高于本窗口可验证能力）；已出决策登记与验收门 `P2-STRUCTURAL-DECISIONS.md`，需独立窗口排期。
7. 工作区 HEAD `bf3f92fc` 之后仍有未提交改动（含本台账所述修复）；本会话未 commit。另一会话的 `mvn -Psecurity verify`（PID 3952）在本轮结束时仍在跑 OWASP NVD 下载，其 dependency-check 出现 CVE URL 超 H2 列宽（外部工具数据问题），未纳入本台账。
8. **外部阻断项人工执行手册**：R-01/R-02/R-03/R-04/R-05/R-09/R-13 的现状/前置/精确命令/验收判据/证据归档/回填方式统一见
   [`docs/operations/V2-EXTERNAL-BLOCKERS.md`](../../docs/operations/V2-EXTERNAL-BLOCKERS.md)（2026-10-20 新增）；
   执行完任一项后按该手册 §0.3 回填本台账对应 `R-xx` 行，未闭环项保留在上面第 1~4 条。
