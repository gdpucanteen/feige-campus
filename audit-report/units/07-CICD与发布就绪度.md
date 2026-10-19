# 单元 7 报告：CI/CD 与发布就绪度

- 审查日期：2026-10-20（Asia/Shanghai）
- 审查基线：Git HEAD=6c2c4d1a，工作区干净
- 审查方式：只读静态审查 + 只读门禁实测（未运行任何部署/编排命令）
- 证据分级图例：**已查证** = 本轮亲自读文件/跑命令确认；**一方声称** = 文档或脚本注释声称但本轮未独立复跑；**未验证** = 明确无证据或证据缺失

---

## 0. 总体结论

CI 门禁体系本身是**全仓最扎实的一层**：`.github/workflows/ci-v2.yml` 把 AGENTS.md 登记的 9 道 V2 门禁全部接线进 CI，且每道门禁配 `--self-test` 判别力自证，fail-closed 语义完整。但 **CI 只到"测试与门禁"为止，没有任何构建镜像、推送镜像、部署 staging/prod 的 job，也没有 environment 审批门**——发布流水线在仓库层面是断的，切换动作全部依赖人工在运维机上执行 PowerShell 脚本。最新一份 closure gate 证据（2026-10-06）结论为 `FAIL / BLOCKED_EXTERNAL`，且该证据相对当前脚本已漂移。发布清单（V2-RELEASE-CHECKLIST.md §10）签核表为空，三条一票否决中第 0.2 条（跨故障域备份）按设计永远不成立（备份镜像内无上传工具）。

**阻断级发现 4 条（R-7-01 ~ R-7-04），重要发现 5 条。**

---

## 1. ci-v2.yml 结构核对（已查证）

### 1.1 触发条件

`ci-v2.yml:9-40`：

| 触发 | 配置 | 评价 |
|---|---|---|
| push | 分支 `[main, codex/v2-foundation, codex/lowcode-platform-foundation]` + paths 过滤（server-v2/**、apps/**、packages/api-contract/**、scripts/v2/**、docker-v2/**、k8s-v2/**、docs/architecture-v2/**、audit-evidence/**、ci-v2.yml 自身） | **已查证**。注释（:11-13）如实记录了 2026-10-18 补分支的原因——门禁只接 main 等于接在一条没人推的分支上 |
| pull_request | paths 过滤（同上去掉小程序整包细节，含 apps/**） | **已查证**。PR 触发不带 push 的小程序整包根路径细节，但 `apps/**` 已覆盖 |
| workflow_dispatch | 有 | **已查证** |
| 并发控制 | `ci-v2-${{ github.ref }}`，cancel-in-progress: true；集成泳道单独 `ci-v2-integration`、cancel-in-progress: false（:213-215） | **已查证**。注释说明自托管 runner 上 Testcontainers 互踩的历史教训（ENV-004），设计合理 |

权限：`contents: read`（:42-43），最小权限。

### 1.2 Job 结构（已查证）

| Job | runs-on | 职责 | 门禁/动作 |
|---|---|---|---|
| v2-purity | ubuntu-latest | 静态门禁（:54-176） | assert-v2-only(+self-test)、check-schema-catalog(+self-test)、check-contract-sync(+self-test)、check-sql-shape(+self-test)、check-v2-migrations(+self-test)、check-gate-runtime --json(+selftest)、check-baseline-table(+selftest)、check-ledger-intact --against=HEAD^(+self-test)、assert-surefire-ran --self-test、verify-import-parity --selftest、check-metric-emission(+self-test)、promtool check rules（断言输出含 SUCCESS）、promtool test rules、promtool check config（断言 rule files found 计数）、extract-k8s-rules + promtool（k8s PrometheusRule）、amtool check-config（pipefail + grep SUCCESS）、prove-alert-delivery.mjs、check-metrics-contract(+selftest) |
| v2-backend-unit | ubuntu-latest | `mvn -B -ntp test` + assert-surefire-ran（--min-tests=1500 --max-skipped=0 --since=本轮起点）+ SpotBugs `-Pci verify -DskipTests`（:178-204） | **已查证**。读数判据刻意排在 SpotBugs 之前（注释 :196-198 说明 feige-platform 2 条 EI_EXPOSE_REP 在飞会先红，读数必须先拿到） |
| v2-backend-integration | `[self-hosted, linux, docker]` | Testcontainers 真库 IT（:206-247） | `mvn -Pintegration test`；判据 `--only=feige-bootstrap --require-suffix=IT --min-suffix=30 --require-each=IT --min-tests=150 --max-skipped=0`。注释 :230-234 如实记录旧 `mvn test -Dgroups=...` 结构空转的历史 |
| v2-dependency-check | ubuntu-latest | OWASP Dependency-Check（:249-286） | NVD_API_KEY 缺失时无 key 也能跑；报告上传 artifact 90 天 |
| v2-frontend | ubuntu-latest | 前端契约/类型/构建（:288-330） | BUG-4 硬编码文案棘轮、BUG-6 注册表直渲、前端 Bug 防御汇总 + 两条 spec、pnpm api:generate/type-check/test、小程序 eslint --max-warnings=0、build:weapp、build:h5（断言 dist/index.html 存在）、assert-v2-only 复跑 |
| evidence | ubuntu-latest，`needs: [v2-purity, v2-backend-unit, v2-frontend]`，`if: always()` | 收集门禁输出到 audit-evidence/ci 并上传 artifact（:332-354） | **注意**：needs 不含 v2-backend-integration / v2-dependency-check；且收集命令全部 `|| true`，失败不阻断 |

**对照 AGENTS.md「V2 门禁」列表（9 道）逐一核对（已查证）：**

| AGENTS.md 登记门禁 | CI 是否接线 |
|---|---|
| assert-v2-only.mjs（含 --selftest） | ✅ v2-purity:72 + v2-frontend:330 |
| check-schema-catalog.mjs | ✅ :76 |
| check-contract-sync.mjs | ✅ :80 |
| check-v2-migrations.mjs | ✅ :90 |
| check-baseline-table.mjs | ✅ :100 |
| check-ledger-intact.mjs | ✅ :106（--against=HEAD^，fetch-depth: 2） |
| check-metric-emission.mjs | ✅ :114 |
| check-metrics-contract.mjs | ✅ :174 |
| check-gate-runtime.mjs --json | ✅ :96（双向兜底：登记的门禁必须被某 job 真实调用） |

另接线了 AGENTS.md 未列但 RELEASE-CHECKLIST §2.1 登记的：check-sql-shape、assert-surefire-ran（双 job）、verify-import-parity、promtool×3、amtool、prove-alert-delivery。**接线完整性：已查证全覆盖。**

### 1.3 fail-closed 语义（已查证）

- 每个 `run:` 步骤失败即 job 失败；未看到任何 `continue-on-error: true` 或 `|| exit 0` 粉饰。
- 对已知"退出码说谎"的工具做了输出断言：promtool（FAILED 但 exit 0，:117-123 注释）、promtool check config glob 落空不报错（:128-140）、amtool 用 pipefail 防 `| tee` 吞退出码（:153-163）。这是有实证的 fail-closed 设计。
- evidence job 的 `|| true` 只影响证据收集，不影响前面 job 的判定。
- 合并阻断：**已查证——CI 没有配置任何 `environment:`、也没有分支保护文件可在仓库内证明 required checks 如何配置**。GitHub branch protection 是仓库外设置，本仓不可见；从文件层面只能确认"job 会红"，不能确认"红了能否真的挡住合并"。

### 1.4 部署步骤（已查证）

**ci-v2.yml 中不存在任何部署动作**：没有 docker build/push、没有 ghcr.io 推送、没有 kubectl apply、没有 environment 审批、没有 manual approval gate。CI 的终点是 test + gate + artifact。镜像构建只存在于本地证据（`audit-evidence/staging-image-build-20261002*.log`、`staging-deploy-20261002.txt`，均为 2026-10-02 人工执行产物）。

> **R-7-01【高/阻断】发布流水线在 CI 层面断裂**：仓库内没有"门禁绿 → 构建镜像 → 部署 staging → 人工审批 → 部署 prod"的任何自动化。RELEASE-CHECKLIST 与 k8s-v2/README 描述的切换流程全部依赖人工在运维机手跑 `blue-green-deploy.ps1` / `kubectl apply -k`。证据：ci-v2.yml:53-355 全文无 deploy 类步骤；k8s-v2/README.md:46-52 部署命令为人工 `kubectl apply`。

### 1.5 其余工作流（已查证）

| 文件 | 内容 | 评价 |
|---|---|---|
| ci.yml | workflow_dispatch only，首步 `::error::...exit 1`（ci.yml:11-14） | **已查证**：V1 CI 的 fail-closed 退休占位，与主对话核实一致 |
| e2e.yml | Playwright E2E，PR on apps/admin/** + manual（:3-8） | 独立工作流，未与 ci-v2.yml 串联；无 live backend 依赖说明 |
| zap-scan.yml | 每日 UTC 18:00 OWASP ZAP baseline，target=`${{ secrets.ZAP_TARGET_URL }}`（:27） | **已查证两处漂移**：① 注释 :7 示例 URL 仍写 `https://api.example.com/v1/actuator/health`——V1 路径，与 V2-only 交付边界矛盾；② :32-34 注释自承"扫描结果失败时不中断整个 CI（仅生成报告）"——ZAP 发现安全问题不构成阻断；③ 无证据表明 ZAP_TARGET_URL secret 已配置（closure 证据里 staging base URL 始终缺失，见 §3） |

---

## 2. 发布清单核对：文档声明 vs 实现（RELEASE-CHECKLIST.md）

### 2.1 三条一票否决（:11-17）

| 判据 | 证据状态 |
|---|---|
| 0.1 任何 SKIP/@Disabled/未跑不得计入通过 | **已查证有机器判据**：assert-surefire-ran `--max-skipped=0` 在 unit 与 integration 两个 job 各判一次（ci-v2.yml:202, 247）；清单 :21-22 自述 2026-10-18 收紧后全仓 skipped=0 |
| 0.2 备份链路必须产出非空且可自证的全量，且当天有一次成功恢复 | **部分成立**：backup-v2.sh 本地产出自证（2026-10-06 closure 证据：38355 字节 / 115 表 / sha256 一致 / PITR GTID 锚点齐全）**已查证**；但"当天有一次成功恢复"与"跨故障域"均**未验证**——见 §3 |
| 0.3 契约/门禁脚本本身要能被证伪（变异检验） | **已查证**：每道门禁配 --self-test/--selftest，且 CI 常驻复核（ci-v2.yml:73-176）；prove-alert-delivery 有三发变异实证（OBSERVABILITY.md:526-528） |

### 2.2 停写闸门（清单 :228, :247-263）

- **compose 形态**：nginx 文件闸门（`/etc/nginx/gate/write-enabled` 存在性），verify-deploy.ps1:253-343 有静态覆盖对账（反代 location 逐个核对 include 闸门或显式豁免）——**已查证该静态对账存在且在 closure 证据里 PASS**。
- **k8s 形态**：ConfigMap `feige-v2-write-gate` → 挂载 `/etc/feige/v2/gate/enabled` → 应用 `WriteGate` 每请求重读。三段链由 verify-deploy.ps1:645-672 跨产物核对（closure 证据 PASS：消费点 = application.yml）。
- **差距**：verify-deploy.ps1 **不在 CI 里**（ci-v2.yml 全文未调用），它是人工/closure gate 调用的脚本；停写闸门链的机器核对只在本地 closure 轮跑过，最新一次是 2026-10-06。

### 2.3 签核表（清单 :277-285）

**已查证：§10 签核表 5 个角色（后端/资金/运维/前端/测试）的"结论"与"签名/时间"两列全部空白**。清单自身要求"带条件通过必须把条件写进 HANDOFF 台账未收口表"——当前没有任何一条签核记录。

> **R-7-02【高/阻断】RELEASE-CHECKLIST §10 签核零记录**：发布判据的人事确认面（资金签备份自证+恢复演练+观察窗口前四条）从未签署。证据：V2-RELEASE-CHECKLIST.md:277-285 表格为空。

### 2.4 §11 Closure gate（:287-316）

最新一份证据 `audit-evidence/closure/2026-10-06T211417761Z/closure-summary.json`（生成时间 2026-10-06T21:19Z，**已查证**）：

- `status=FAIL / exitCode=1`，blockers = alert-delivery、payment-sandbox、product-acceptance；
- strict-config（即 verify-deploy.ps1 production Strict）：PASS 57 / FAIL 4 / SKIP 2，失败项包括 `RSA_PRIVATE_KEY`、`WECHAT_APP_SECRET`、`PAYMENT_CALLBACK_IP_WHITELIST`、`TRUSTED_PROXY_PREFIXES` 缺失；
- alert-delivery：BLOCKED_EXTERNAL（路由面 11 条断言全绿，但真 IM 未证）；
- payment-sandbox：BLOCKED_EXTERNAL（missing V2_PAYMENT_BASE_URL）；
- product-acceptance：BLOCKED_EXTERNAL（missing V2_BASE_URL）；
- recovery-drill：PASS（D1-D4 全过，见单元 8）。

> **R-7-03【中】Closure 证据与当前脚本已漂移**：2026-10-06 的 strict-config FAIL 项含 `RSA_PRIVATE_KEY`、`WECHAT_APP_SECRET`、`PAYMENT_CALLBACK_IP_WHITELIST`、`TRUSTED_PROXY_PREFIXES`，但当前 verify-deploy.ps1:99-107 的 required 清单与注释显示这四项已被刻意移除（X-14/X-15 清理：全仓无消费方），脚本已把后两项改为 INFO 而非 FAIL。即：**最新 closure 证据跑的是旧版脚本，按当前脚本重跑会少 2-4 个 FAIL**。这不是"发布更接近就绪"的证据，而是证据未复跑——清单 :8 要求"每条判据必须留命令+输出+时间戳"，当前最新 closure 证据已 14 天（2026-10-06 → 2026-10-20）且跨了脚本版本。

### 2.5 文档声明 vs 实现的其余差距

| 清单声明 | 实现现状 | 分级 |
|---|---|---|
| :204 "prod 只校验密钥形状，不校验该启用的是不是真配了——§6 开关必须逐条人工确认" | compose 有 `V2ProductionCapabilityGuard`（compose :405-407, :423-424 注释：prod 下桩能力拒绝启动）——比清单声明的更严 | 已查证（注释层面，Guard 本身未本轮独立复跑） |
| :197 "EVENTS_TRANSPORT 默认 memory，多副本必须 rabbit" | compose :407 默认已是 `rabbit`，且 prod profile 拒绝 memory | 已查证，实现优于文档默认值描述 |
| :245 "观察窗口判据由 scripts/v2/blue-green-deploy.ps1 按 v2-alerts.yml 的 6 条 PromQL 轮询" | blue-green-deploy.ps1 存在（verify-deploy.ps1:593 引用其路径与 /api/v2/ 轮询点），但**该脚本从未在 CI 或证据中真跑过一次完整切换**；k8s-v2/README:160 自承"本机 kubectl 只有客户端、无集群连接" | 未验证 |
| :186 "V2RestoreDrillOverdue >45 天告警为恢复演练而设" | 告警规则在仓内（门禁实测确认 40 条规则全量对账 PASS）；但 restore-drill.ps1 **真跑未验证**（见单元 8 §4），即这条告警的消费对象本身从未成功推送过 | 未验证 |

---

## 3. scripts/v2 部署编排脚本核对

| 脚本 | 职责（本轮通读） | 破坏性/幂等性 | 分级 |
|---|---|---|---|
| verify-deploy.ps1 | 离线静态核对 compose+k8s 清单：服务集合、healthcheck/资源限制、日志滚动、quorum 队列、nginx 闸门覆盖、k8s kind/副本/探针/安全上下文/凭据注入、队列契约 EventKind↔definitions.json、旧环境残留、切换判据端点跨产物一致性、停写闸门三段链、readiness 分组覆盖面（全文 720 行） | **已查证**：脚本头注释 :9 明言"本脚本不部署任何东西，也不实现蓝绿/灰度/回切"；production 自动 Strict（:45）；无破坏性操作。幂等性：纯只读检查，天然幂等。不调用 docker/kubectl 时退化为静态文本检查（:196-199, :356-370） | 已查证 |
| blue-green-deploy.ps1 | W4 归属的一次性切换脚本（停写→迁移校验→只读检查→开写→观察） | **未本轮通读全文**（审查范围外）；其存在与轮询端点被 verify-deploy.ps1:593, :675-683 静态引用并核对过 X-Client-Version 探测头 | 一方声称 |
| backup-v2.sh | 全量 dump + binlog/GTID 锚点 + sha256；跨故障域上传分支 | **已查证限制**：compose :590-594 注释自承 mysql:8.4 镜像内无 rclone/aws/gsutil，"OBJECT_STORAGE_URI 分支永不生效、脚本恒 exit 3"；closure 证据实测 exit 3 命中 | 已查证（缺口） |
| restore-drill.ps1 | 真恢复脚本的执行护栏自检（-SelfTest 只读） | 真跑需 mysql CLI + 3306/9091 端口发布，本机不可行（b4-recovery43 证据 :74 自承） | 未验证 |
| run-closure-gates.mjs | 三值门禁 PASS/FAIL/BLOCKED_EXTERNAL，写 closure-summary.json | 最新证据见 §2.4；其 BLOCKED_EXTERNAL 语义（"不得转成 pass"）与清单 :301-307 一致 | 已查证 |

> **R-7-04【高/阻断】跨故障域备份在实现上不存在**：备份容器镜像无任何上传工具，OBJECT_STORAGE_URI 留空时脚本按设计 exit 3（compose :591-594 注释 + closure 证据实测）。RELEASE-CHECKLIST 0.2 要求"备份链路产出非空且可自证的全量"——本地产出成立，但"跨故障域"这一条（RPO 成立的前提）按当前实现永远无法满足，必须先拍板换镜像或承认 RPO 目标不成立（compose 注释 :594 自承"收口要先拍板"）。

---

## 4. 未验证项清单逐项核对（对照 AGENTS.md 与清单声明）

| 未验证能力 | 证据现状 | 分级 |
|---|---|---|
| 真实通知（短信/推送/钉钉）投递 | alertbridge 替身路由断言全绿（OBSERVABILITY.md:515-527）；真 IM 需 staging 注入真 token，无证据；closure 证据 classification=BLOCKED_EXTERNAL / production_proof=false | **未验证**（已登记） |
| 真实支付回调（微信回调/退款/提现/对账） | payment-sandbox BLOCKED_EXTERNAL（missing V2_PAYMENT_BASE_URL）；product-acceptance BLOCKED_EXTERNAL（missing V2_BASE_URL） | **未验证**（已登记） |
| 对象存储（OSS/MinIO 真上传） | MinIO 仅在 `--profile storage` 下启动；OSS_ENABLED 默认 false；VerificationEvidencePort 唯一实现是拒绝式桩（清单 :232） | **未验证**（已登记） |
| 目标集群（k8s staging/prod） | k8s-v2/README:160-162 自承：kubectl 仅客户端、无集群连接、未做 apply --dry-run=server、未验证 ServiceMonitor/PrometheusRule CRD 是否存在、未验证 NetworkPolicy/PSS 生效 | **未验证**（已登记） |
| 恢复演练（见单元 8） | recovery-drill.mjs Docker-backed D1-D4 有 2026-10-06 证据；restore-drill.ps1 真跑无证据 | 部分已查证 / 部分未验证 |
| HA 中间件（MySQL 主从/Redis Sentinel/RabbitMQ quorum 集群） | docker-v2 单副本 staging；k8s-v2 不部署中间件，README:112 自承"当前清单没有证明任何数据层 HA" | **未验证**（已登记） |
| 密钥/TLS 生产注入 | k8s secret 模板全占位符、未列 resources（verify-deploy PASS）；Ingress TLS 指向 secret `feige-v2-tls` + host `v2-api.example.invalid`（ingress.yaml:44-45）占位；生产 Secret/KMS 注入无证据 | **未验证**（已登记） |
| 跨故障域备份 | 见 R-7-04，实现缺口 | **未验证且按设计不成立** |

---

## 5. 发现汇总

| 编号 | 级别 | 发现 | 证据 |
|---|---|---|---|
| R-7-01 | 高/阻断 | CI 无任何构建/部署/审批 job，发布流水线在仓库层面断裂 | ci-v2.yml:53-355；k8s-v2/README.md:46-52 |
| R-7-02 | 高/阻断 | RELEASE-CHECKLIST §10 签核表全空白，人事确认面零记录 | V2-RELEASE-CHECKLIST.md:277-285 |
| R-7-03 | 中 | 最新 closure 证据（2026-10-06）相对当前 verify-deploy.ps1 已漂移（RSA_PRIVATE_KEY/WECHAT_APP_SECRET/TRUSTED_PROXY_PREFIXES/PAYMENT_CALLBACK_IP_WHITELIST 四项 FAIL 已被脚本刻意移除），14 天未复跑 | closure-summary.json:24；verify-deploy.ps1:99-107 |
| R-7-04 | 高/阻断 | 跨故障域备份实现缺口：备份镜像无上传工具，RPO 跨域前提按设计不成立 | docker-compose.yml:590-594；closure recovery-drill 实测 exit 3 |
| R-7-05 | 中 | verify-deploy.ps1（清单层门禁）不在 CI 中，仅靠人工/closure 轮调用 | ci-v2.yml 全文 grep 无调用 |
| R-7-06 | 中 | ZAP 工作流注释仍引用 V1 路径 `/v1/actuator/health`，且扫描失败不阻断合并 | zap-scan.yml:7, :32-34 |
| R-7-07 | 低 | evidence job needs 不含 integration/dependency-check，证据归档覆盖面不全 | ci-v2.yml:335 |
| R-7-08 | 低 | closure 证据 alert-delivery manifest 自承 external_labels（Prometheus 侧 stack 标签）那一档仍未证 | OBSERVABILITY.md:524-525；closure-summary.json:45 |

**已查证为正向的事实**：9 道 AGENTS.md 门禁全部接线 CI 且配自证；promtool/amtool 已知"退出码说谎"问题均以输出断言绕过；assert-surefire-ran 双 job 判 skipped=0；V1 ci.yml fail-closed 退休；dependency-check 有 NVD_API_KEY 降级路径；缓存策略合理（setup-java maven cache、pnpm cache、OWASP DB 单独 cache key）。
