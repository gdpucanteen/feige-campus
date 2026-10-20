# 2026-10-18 第二轮审计修复复验矩阵

- 生成时间：2026-10-20（Asia/Shanghai），复验人：backend-state（只读）
- 按对：`git rev-parse HEAD` = **bf3f92fca3dcf0038dc96dfd994925579cb26199**
  （2026-10-20 06:55:13 +0800，分支 `codex/lowcode-platform-foundation`）
- 工作树状态：`git status --porcelain` = **154 项**（含并行会话未提交改动：ci-v2.yml / docker-compose / k8s overlays / application.yml / nginx 等；见 §5.3）
- 证据边界（先读）：
  1. **本目录只读复验**：未改任何代码、未跑 `mvn`（PID 3952 的 `-Psecurity verify` 当时仍在跑，遵守 R-22）、未 `git commit`。本文件是唯一新增产物。
  2. "已验证"= 修复代码在 HEAD（或已跟踪 git 跟踪/提交）+ 有**断言旧错误复现点**的回归测试 + 有**既有实跑日志**（10-18 门禁归档 / 10-20 隔离复跑 / 共享树单测）。**不是本轮重新跑出来的读数**；报告内每条均给证据路径，可复核。
  3. 当前工作树 ≠ HEAD：2026-10-20 08:57 的共享树单测跑的是"HEAD + 未提交改动"；CI 是否绿未验证（本目录无 Actions 访问证据）。
  4. 本矩阵只覆盖 10-18 第二轮审计修复项（Lead task-21 给定清单），不重列 10-20 权威审计 R-01..R-30（见 `audit-evidence/20261020-remediation-ledger/README.md`）。

## 1. 清单来源与判定口径

**缺陷清单来源**（按优先级）：
1. Lead 任务说明中的 10-18 第二轮审计项（15 类，覆盖安全端点权限/审计、XFF 信任链、V94 占座泄漏、二次退款工单、平台佣金入收入、提现驳回/放款竞态、compose 端口/replicas、nginx 写闸门 admin、备份指标假绿、login_audit PII+保留期、EXIF PNG/WebP、SSE 上限、新写路由限流、前端登录日志/策略页/SSE 错误、CI 分支/权限/证据）。
2. 修复提交：`3414b720`（V86–V95 安全战役+运营闭环，2026-10-19 05:48）、`35904974`（根环境/网关写闸/审计证据/工具链收尾，05:49）、`a3a6eb64`（安全中心三视图+SSE 接入，05:49）、`bf3f92fc`（发布流水线第一截/备份镜像，10-20 06:55），以及 `a6e2e3dd`/`38df1680`（佣金腿 IT 口径）、`9b24c182`/`d42d1307`（合并回归收口）等。
3. 代码内显式引用"2026-10-18 审计"的注释（可直接定位修复点）：`server-v2/feige-bootstrap/src/main/resources/application.yml:114-121`（XFF）、`docker-v2/nginx/includes/write-gate.inc`（admin 写闸门遗漏）、`docker-v2/docker-compose.yml:16,361`（副本/端口）、`scripts/v2/verify-deploy.ps1`（写入口静态对账）。
4. 10-18 修复后归档：`audit-evidence/20261018-gates-and-audit/README.md`（11 道门禁 exit 0 + 改动清单）。
5. 10-20 deepdive 中复述的 10-18 遗留：`audit-report/deepdive/04-安全-深挖.md`、`07-发布流水线-深挖.md`、`08-基础设施HA备份-深挖.md`、`17-资金支付合规-深挖.md`。

**判定口径（三类）**：
- **A 已验证**：修复代码在 HEAD + 存在断言旧错误的回归测试（类/方法级）+ 存在覆盖该修复的既有实跑日志（单测/集成/门禁/真跑脚本）。
- **B 仅代码/证据不足**：修复代码存在（HEAD 或工作树）且有测试类，但**没有能证明"修复后行为"的实跑证据**（或只有静态/部分证据）；代码本身不代表回归已闭合。
- **C 未找到证据**：当前 HEAD 与工作树都找不到修复或测试（疑似回归/被覆盖）。

## 2. 复验矩阵

| # | 缺陷项（10-18 第二轮审计） | 修复文件 / 提交 | 回归测试 | 当前证据 | 结论 |
|---|---|---|---|---|---|
| 1 | 安全端点细粒度权限 + 敏感动作审计 | `feige-identity/.../AdminPermissionCatalog.java`（security.login-logs/security.policy/security.ip-whitelist 等）；`feige-web/.../security/AdminPermissionInterceptor.java:100-119`（47 条 path→permission 规则，含 security/ad-slots/activity-signups）；`feige-platform/.../AdminAuditService.java:260-266`（SECURITY_POLICY_UPDATE / IP_WHITELIST_ADD/REMOVE / LOGIN_LOGS_VIEW）；`V2AdminSecurityController`。提交 `3414b720`（+`a3a6eb64` 前端）。 | `feige-web/.../security/AdminPermissionCoverageTest.java`（解析 openapi，断言每条 /admin 操作都有权限键，含分母自证）；`AdminPermissionEnforcementTest.java`（:308/:321 security/policy 伪造令牌拒绝/放行）；`AdminPermissionRegistryTest.java`；`V2AdminSecurityControllerTest.java`（:70 登录日志缺省 success=全部、:97 策略更新审计、:118 白名单增删审计）。 | 2026-10-20 08:57 共享树 `mvn -B -ntp test`（`audit-evidence/20261020-shared-tree-verification/mvn-test-20261020-085755.log`）**BUILD SUCCESS**，0 条 `Failures/Errors: [1-9]`；类级 DisplayName "AdminPermissionInterceptor：端到端强制/注册表守恒"、"注册表覆盖不变量" 均在日志中执行（各 ×2）。 | **A** |
| 2 | XFF 信任链（客户端伪造 XFF 绕过限流/IP 白名单） | `feige-bootstrap/.../application.yml:114-121`：`server.forward-headers-strategy: native`（禁 framework/ForwardedHeaderFilter 取 XFF 最左值），注释显式引用 2026-10-18 审计；`docker-v2/nginx/includes/proxy.inc:5-8`：`X-Real-IP $remote_addr` + `X-Forwarded-For $remote_addr`（覆写而非追加）。提交 `3414b720`。 | **未找到伪造 XFF 的回归测试**（全仓 `src/test` 无 `X-Forwarded-For`/`X-Real-IP` 断言）。 | 代码/配置在 HEAD；2026-10-19 defense 运行时读到的运行 jar 生效配置却是 `forward-headers-strategy: framework`（`audit-evidence/defense-20261019T230512Z/running-jar-ratelimit.txt:98`），与 HEAD 源码不一致（该 jar 疑似修复前构建，见 §3 R2）。 | **B**（代码在、缺回归测试与当前构建运行时证据） |
| 3 | V94 活动报名占座泄漏（候补递补 CAS 冲突后座位不守恒） | `feige-platform/.../operation/ActivitySignupApplicationService.java:143-167`（`promoteNext` 3 次重试；CAS 失败先 `signups.releaseSeat` 归还刚占座再重读队首，注释点名"不还座会让 signed_up_count 永久 +1"）；`V94__activity_signup.sql` + `U94`。提交 `3414b720`。 | `feige-platform/src/test/.../ActivitySignupTest.java:221-243`（`promotionCasConflictDoesNotLeakSeat`，DisplayName 明写"回归 V94 占座泄漏"）；:111 并发抢座不超卖。 | 共享树单测日志含 DisplayName "活动报名：名额裁决、候补递补与签到核验"（×2），feige-platform 模块 0 失败；10-20 隔离集成复跑（`20261020-r06-r16-integration`）含活动/真库链路且 61 IT 全绿。 | **A** |
| 4 | 二次退款工单被 `uk_settlement_unique_key` 堵死（钱锁担保户） | `V95__settlement_ticket_scope.sql` + `U95`（已 `git ls-files` 确认跟踪）：`unique_suffix` 加入唯一键，ESCROW_REFUND 取 `business_event_id`（工单级），其余取 kind；旧数据回填后再换键。提交 `3414b720`。 | `feige-money/src/test/.../TicketScopedSettlementTest.java:44-68`（同订单第二张部分退款必须 SETTLED；同工单重放幂等）。 | 共享树单测日志含 DisplayName "结算唯一键工单粒度 + 平台佣金 + 提现终态"（×2），feige-money 模块 0 失败；10-20 隔离集成复跑日志实见 Flyway "Successfully applied 95 migrations … now at version v95"（`20261020-r06-r16-integration/mvn-integration.log`）。 | **A** |
| 5 | 平台佣金（买家服务费+卖家佣金）从不确认收入、永久挂担保负债 | `SettlementCommand.SettlementKind.SECONDHAND_PLATFORM_FEE`（feige-contracts）；`SettlementLegPlanner`（escrow→revenue 双式腿）；`CommerceSettlementWorker` 路由；`TradeApplicationService` 投递；V95 同批次。提交 `3414b720`（IT 口径 `a6e2e3dd`/`38df1680`）。 | `TicketScopedSettlementTest.java:85-106`（`platformFeeBooksEscrowToRevenue`：担保户负债减少 / 收入增加且平衡）；`SecondhandArbitrationSettlementIT`（佣金腿入队期望 4 处，提交 `38df1680`）。 | 共享树单测日志含同一 DisplayName（×2），money 0 失败；10-20 隔离集成复跑 61 IT/284 tests 绿（含 `SecondhandArbitrationSettlementIT`、`ConcurrentSettlementIT`）。 | **A** |
| 6 | 提现"驳回 vs 放款"竞态（已驳回 FAILED 提现被复活放款） | `WalletApplicationService.java:205-222`（completeWithdrawal 只做快速失败提示，真正裁决移进事务）；`SettlementApplicationService.settlePendingOnly(...)`（事务内行锁 + 只接受 PENDING）；`SettlementRecord` 状态机配合。提交 `3414b720`。 | `TicketScopedSettlementTest.java:107-125`（`rejectedWithdrawalCannotBeResurrected`：settlePendingOnly 拒绝 FAILED 单）；`RefundAndWithdrawalReplayTest`、`WithdrawalAdminQueueTest`。 | 共享树单测日志含上述 DisplayName（×2），money 0 失败。 | **A** |
| 7 | compose 端口/replicas 冲突（`127.0.0.1:8082` 与 `--scale backend=2` 互斥） | `docker-v2/docker-compose.yml`：`replicas: 1`（单副本 staging 基线），:16/:361 注释写明多副本必须先去宿主端口映射；`.env.example`/README 同步。提交 `35904974`。 | 静态判据：`scripts/v2/verify-deploy.ps1` 对 compose 的接管；10-18 起门禁电池含部署检查。 | `audit-evidence/20261020-final-gates/verify-deploy-staging-20261020-085319.log`：**PASS 62 / FAIL 0**（含端口/副本/写入口接线对账，见该目录 README/ledger）。工作树另有 R-13 未提交改动，但未触碰 replicas/端口（§3 R6）。 | **A**（静态+部署校验） |
| 8 | nginx 写闸门未覆盖 `/api/v2/admin/`（停写窗口管理端仍可写） | `docker-v2/nginx/includes/write-gate.inc`（判据唯一实现，文件头注释点名"2026-10-18 审计发现 admin location 从未 include 闸门判据"）；`nginx.conf:234-237` admin location `include write-gate.inc`；callbacks 显式 WRITE-GATE-EXEMPT。提交 `35904974`。 | `verify-deploy.ps1` 静态对账"所有写入口 location 必须含写闸门"；10-20 部署接线证据 `audit-evidence/20261020-r13-deployment-wiring/`；nginx `-t` 验证（r13-hardening）。 | `20261020-final-gates/verify-deploy-staging-*.log` PASS 62/FAIL 0；`20261020-r13-security-hardening/README` 记录 nginx -t + 实容器 curl。 | **A**（静态+部署/配置实测） |
| 9 | 备份指标假绿（未上传也推 `last_success`） | `scripts/v2/backup-v2.sh:232-243`：只有 `UPLOAD_STATE == ok` 才 printf `v2_backup_last_success_timestamp_seconds`/`v2_backup_size_bytes`，否则明确记"不计为可用备份"；`docker-v2/monitoring/rules/v2-alerts.yml:242,277` 有 `absent(...)` 伴生告警。提交 `35904974`（+`bf3f92fc` 工具链）。 | 无单测；见右列证据。 | 真跑证据（成功路径）：`audit-evidence/20261020-r04-backup-image/README.md:58-74` — 148/148 表、`BACKUP_EXIT=0`、`upload_state=ok`、size 254260、rclone 上传+读回 sha256 一致（`20261020-r04-object-storage/` 再证 S3 协议五方一致）。**失败分支（upload_state != ok 不推指标）只有静态代码，无失败路径实跑**。 | **B**（成功路径已实测；失败分支证据不足） |
| 10 | login_audit PII 明文 + 无保留期清理 | `feige-identity/.../domain/LoginIdentifierMasker.java`（手机 138****1234 / 邮箱首字符+域名）；`LoginAuditPort`；`JooqLoginAuditRepository`；`feige-bootstrap/.../event/LoginAuditRetentionWorker.java`（按 retention_days 清理，多副本幂等）；`V86__login_audit.sql`+`U86`。提交 `3414b720`。 | `LoginAuditPiiTest`（DisplayName "登录审计：写入脱敏与保留期清理"）、`LoginAuditRecordTest`、`LoginAuditRetentionWorkerTest`（"登录审计保留期清理 worker"）。 | 共享树单测日志含两个 worker/PII DisplayName（各 ×2），feige-identity/feige-bootstrap 0 失败。 | **A** |
| 11 | EXIF 只覆盖 JPEG，PNG/WebP 元数据未剥离 | `feige-platform/.../media/ImageMetadataStripper.java`（按容器分派：JPEG 复用 `JpegMetadataStripper`；PNG 删 eXIf/XMP 文本块；WebP 删 EXIF/XMP chunk 并重算 RIFF 长度）；`V90`/`V95` 系列 media strip_exif 接线。提交 `3414b720`。 | `ImageMetadataStripperTest`（DisplayName "图片元数据剥离：PNG/WebP 扩展"；PNG eXIf/XMP 删除保留像素、WebP EXIF/XMP 删除+VP8X 清位、畸形输入 fail-safe）。 | 共享树单测日志含该 DisplayName（×2），feige-platform 0 失败。 | **A** |
| 12 | SSE 审核推送无订阅上限（可无限开流/内存放大） | `feige-web/.../sse/AdminReviewNotificationHub.java`：每租户 64 条 / 每管理员 5 条硬上限，超限明确 `RATE_LIMITED` 拒绝；扇出队列有界（256）饱和丢弃。提交 `3414b720`。 | `AdminReviewNotificationHubLimitTest`（"人工审核 SSE：订阅上限与配额回收"）+ `AdminReviewNotificationHubTest`。 | 共享树单测日志含 Limit DisplayName（×2），feige-web 912 tests 0 失败。 | **A** |
| 13 | 新写路由无应用层限流（课程评分/活动报名/媒体字节上传等） | `feige-bootstrap/src/main/resources/application.yml:235-236` 单行 20 条 rules，新增 `/api/v2/courses/{courseId}/ratings`、`/api/v2/activities/{activityId}/signups`、`/api/v2/media/{id}/bytes`（以及资金 4 条）；`RateLimitPolicy` 档位目录 + 契约 429。提交 `3414b720`（论坛域此前 `67e87bcb`）。 | `RateLimitDeclarationCoverageTest`（在册缺口清零 + 单行解析守卫）、`RateLimitShippedRulesTest`、`RateLimitFilterTest`（:11 用例绿）、`V2RateLimitE2EIT`。 | 共享树单测日志含 `RateLimit...` 测试执行且 web/bootstrap 0 失败；`tmp/r13-*` 之外，10-19 defense 有运行态限流证据（`defense-20261019T230512Z/ratelimit-run.txt`），但该次运行的规则面/构建早于本批新端点，新端点 429 **未逐条实测**（§3 R6）。 | **A**（声明+对账单测）／新端点运行态待验证 |
| 14 | 前端登录日志页不传 success（服务端缺省=false 只显示失败） | `apps/admin/src/v2/views/security/login-logs/index.vue`（三态：全部/成功/失败，全部时不传 success）；提交 `a3a6eb64`。 | `apps/admin/src/v2/views/security/login-logs/index.spec.ts`（:53 默认"全部"不传 success；:63 三态显式传 true/false；:87 与异常筛选叠加）。 | **未找到修复提交（a3a6eb64，10-19 05:49）之后的前端测试实跑日志**；10-18 归档 `tmp-snapshot-0409/test-root5.txt` 虽为前端全量绿，但时点 04:09 早于修复。 | **B**（代码+spec 存在，无修复后实跑证据） |
| 15 | 前端安全策略页 GET 失败仍可保存 / 整包 PUT 覆盖（伪阈值可编辑） | `apps/admin/src/v2/views/security/policy/index.vue`（GET 失败渲染错误态、保存入口不可达；只提交 dirty 键；未开通后端键显式禁用）；提交 `a3a6eb64`（+10-19 后续改动）。 | `apps/admin/src/v2/views/security/policy/index.spec.ts`（:70 GET 失败 onSave 不发 PUT；:85 只提交 dirty 键；伪阈值说明）。 | 同 #14：无修复后前端实跑证据。 | **B** |
| 16 | 前端 SSE 401 静默空转重连（审核提醒静默死亡） | `apps/admin/src/v2/shared/reviewNotifications.ts:12-16,89`（401 → 停止重连、`auth-failed`、`onAuthError` 刷新/重登，恢复才重连；其余断线指数退避）；提交 `a3a6eb64`（后 10-19 文案/契约收口 `d42d1307`）。 | `apps/admin/src/v2/shared/reviewNotifications.spec.ts`（:65 "401：停止重连、报告 auth-failed，不再按退避空转"）。 | 同 #14：无修复后前端实跑证据。 | **B** |
| 17 | CI 在飞分支不触发 / workflow 权限过大 / skip 阈值不严 / 证据缺失 | `.github/workflows/ci-v2.yml:12-14`（push 分支 + `codex/lowcode-platform-foundation`）、:42 与 e2e.yml:11-12 `permissions: contents: read`、:209/:254 `--max-skipped=0`、:209 `--since` 防旧报告；`.nvmrc` Node 22 + engines 收窄；证据归档约定。提交 `35904974`（`bf3f92fc` 续加发布镜像 job）。 | 门禁自证：`assert-surefire-ran.mjs --self-test`；`check-gate-runtime` 对 workflow 接线对账。 | 10-18 归档：`audit-evidence/20261018-gates-and-audit/gates-final-summary-20261018-054237.txt` 11 道门禁 EXIT=0；10-20 最终电池：`audit-evidence/20261020-final-gates/gates-battery-20261020-085319.log` **12/12 green** + HEAD bf3f92fc。**CI 实际运行绿未验证**（无 Actions 访问；10-18 文档明确"工作区绿≠提交态绿"）。 | **A**（静态+门禁电池；CI 运行未验证） |

**分类小计**：A = 12 项（#1/3/4/5/6/7/8/10/11/12/13/17）；B = 5 项（#2 代码在缺回归测试与当前运行时证据；#9 成功路径实测、失败分支缺证据；#14/#15/#16 代码+spec 在、无修复后实跑证据）；C = **0 项**（未发现整项修复缺失）。

## 3. 疑似回归 / 缺口（不静默，按可操作性排序）

- **R1（中）HEAD 仍含 k8s `TRUSTED_PROXY_PREFIXES` 幽灵键**：`git show HEAD:k8s-v2/overlays/production/backend-config-patch.yaml` 仍有 `TRUSTED_PROXY_PREFIXES: "REPLACE_ME_INGRESS_SERVICE_CIDR"`（staging 同样）。10-20 R-07 的清理**只存在于当前未提交工作树**（`k8s-v2/overlays/*` 仍 `M`）。若工作树改动丢失，HEAD 会退回"注释说没有该键、清单里却有"的自相矛盾状态；建议随下一笔提交固化并跑 `kubectl kustomize` + `verify-deploy`。（相关但严格说不属 10-18 的 15 项，属于 XFF/部署面残留）
- **R2（中）XFF 修复缺运行时证据且 defense 旧 jar 与之不一致**：10-19 defense 的 `running-jar-ratelimit.txt:98` 显示运行态 `forward-headers-strategy: framework`，与 HEAD 源码 `native` 不同 —— 需确认该 jar 是否修复前构建；若为修复后构建，则是真回归（XFF 信任链未生效）。当前无法在只读+禁 mvn 条件下证实，标**待证实**。
- **R3（低-中）无 XFF 伪造回归测试**：仓库 `src/test` 内没有"客户端自带 X-Forwarded-For 不被采信 / nginx 覆写后 $remote_addr 生效"的断言；该项只有代码+注释+部署静态对账，建议补 web 层 `V2Requests`/限流过滤器级测试。
- **R4（低）前端三项（#14/#15/#16）无修复后实跑证据**：spec 断言已精确复现旧缺陷，但 10-19 修复提交后没有前端测试日志归档；现有最近前端日志是 10-18 04:09（早于修复）与 10-18 04:14 全量绿（同样早于）。建议在下一轮把 `pnpm --filter @feige/admin exec vitest run` 输出归档到 audit-evidence。
- **R5（低）备份指标失败分支无回归测试**：`upload_state != ok` 时不推 last_success 的分支只有静态代码；r04 真跑只覆盖成功路径。建议补 shell 单测/失败注入（或在本机以 OBJECT_STORAGE_URI 不可达跑一次 exit 3 并断言 Pushgateway 未刷新）。
- **R6（低）新写路由限流的运行态 429 未逐条实测**：20 条声明与对账单测已绿，但 courses ratings/activity signups/media bytes 三条新端点的真实 429 没有日志；10-19 defense 运行的是旧规则面/旧构建。
- **R7（信息）工作树/HEAD 漂移**：共 154 项未提交改动（ci-v2.yml、docker-compose.yml、k8s overlays、application.yml、nginx 等由并行会话）；本矩阵的"已验证"证据有相当部分来自共享树运行（HEAD+工作树）而非提交态。**建议在 worktree 收口后按 CI 口径复跑一次**；不可把本矩阵当成 CI 绿或提交态证据。
- **R8（信息）共享树单测 gate 的特殊读数**：`assert-surefire-unit-20261020-085733.log` 汇总 tests=3488/0/0/0 且各模块 ✓，但 `assert-surefire exit=1` 的原因全是 **R4 报告早于本轮开始时间**（bootstrap 旧 IT XML 是集成泳道遗留），不是测试失败。引用 3488 这个数时须知道它含旧 IT 报告；新鲜的 `mvn test` 自身 BUILD SUCCESS 见 `mvn-test-20261020-085755.log`。

## 4. 核实无问题 / 非缺陷（避免误报）

1. **V95 迁移成对且已跟踪**：`git ls-files` 同时列出 `V95__settlement_ticket_scope.sql` 与 `rollback/U95__settlement_ticket_scope.sql`；10-18 归档与 10-20 独跑集成的迁移门禁均 exit 0（真库实见 95 migrations）。
2. **权限注册表确实覆盖新增后台路由**：`AdminPermissionInterceptor` 47 条规则包含 `security/login-logs|policy|ip-whitelist`、`ad-slots**`、`activity-signups**`、`courses**`、`settings/**`（`V2AdminPaymentSettingsController` 走 `/settings/**` 规则，不是缺口）；`AdminPermissionCoverageTest` 在共享树单测日志中已执行且绿。
3. **V94 契约红灯已修**：`V2CampusControllerTest` 曾断言 `$.signedUpCount doesNotExist`（10-18 在途红），当前改为详情 `.value(0)` 并注释"V94 起 signedUpCount 是真实事实"；列表响应仍按旧契约不返回该字段——与 V94 语义一致。
4. **并行会话没有覆盖 XFF/限流配置**：`git diff -- server-v2/.../application.yml` 无 `forward-headers|X-Forwarded|ratelimit|rules|scope` 相关增删；20 条 rules 仍为单行（对账测试解析前提）。
5. **compose 工作树改动不是回归**：diff 仅新增 R-13 回调 IP 白名单/Admin 白名单开关（`PAYMENT_CALLBACK_IPS`/`FEIGE_V2_ADMIN_IP_WHITELIST_REQUIRED`），未触碰 `replicas: 1` 与 `127.0.0.1:8082`，10-18 的端口/副本处置保持。

## 5. 证据索引与命令记录

### 5.1 关键证据路径（均为既有文件，本次未生成）
- 10-18 改后门禁与改动清单：`audit-evidence/20261018-gates-and-audit/README.md`、`gates-final-summary-20261018-054237.txt`（11 道 EXIT=0）、`surefire-summary-*.txt`（工作区读数，含并发警告）。
- 10-20 最终门禁电池 12/12：`audit-evidence/20261020-final-gates/gates-battery-20261020-085319.log`；staging verify-deploy PASS 62/0：`verify-deploy-staging-20261020-085319.log`。
- 10-20 共享树单测（HEAD+工作树）：`audit-evidence/20261020-shared-tree-verification/mvn-test-20261020-085755.log`（BUILD SUCCESS，0 `Failures: [1-9]`/`Errors: [1-9]`）、`assert-surefire-unit-20261020-085733.log`（11 模块 ✓；exit 1 仅 R4 stale-mtime）。
- 10-20 隔离真库集成（61 IT/284 tests/0/0/0 + Flyway V95）：`audit-evidence/20261020-r06-r16-integration/`（README、mvn-integration.log、surefire-totals.txt、assert-surefire.log）。
- R-13 安全链运行态：`audit-evidence/20261020-r13-runtime/README.md`（空表拒绝启动/播种成功/回调 403/放行/不命中）；定向测试 `tmp/r13-web-security-test.log`（34/34）、`tmp/r13-bootstrap-test.log`（6/6）。
- R-04 备份镜像/对象存储：`audit-evidence/20261020-r04-backup-image/README.md`（148/148 表、upload_state=ok、exit 0）、`audit-evidence/20261020-r04-object-storage/`（S3 协议五方一致）。
- 10-19 防御演练：`audit-evidence/defense-20261019T230512Z/`（backup/restore/ratelimit 运行输出；注意 R2 旧 jar 配置不一致）。
- 10-20 整改台账（R-01..R-30）：`audit-evidence/20261020-remediation-ledger/README.md`。

### 5.2 本次使用的命令（只读）
```powershell
git rev-parse HEAD; git log -1 --format='%h %ci %s'; git status --porcelain
git log --oneline --reverse 1f30575c..HEAD
git log --oneline -S 'SECONDHAND_PLATFORM_FEE' -- server-v2
git log --oneline -S 'forward-headers-strategy: native'
git log --oneline -3 -- <key fix files>
git ls-files -- '.../migration/V95*' '.../migration/rollback/U95*'
git show HEAD:k8s-v2/overlays/production/backend-config-patch.yaml | Select-String TRUSTED_PROXY
git diff -- docker-v2/docker-compose.yml; git diff -- server-v2/.../application.yml
Select-String / Get-Content / Get-ChildItem（源码、测试、audit-evidence 与 deepdive 报告）
```
（未执行：`mvn`、`pnpm`、任何 git 写操作、任何源码/配置修改；除本 README 外无新文件。）

### 5.3 复验时点的未提交改动分布（`git status --porcelain` 154 项，仅列与本矩阵相关者）
`M .github/workflows/ci-v2.yml`、`M docker-v2/docker-compose.yml`、`M docker-v2/nginx/conf.d/mini-h5.conf`、`M k8s-v2/{base,overlays,...}`、`M server-v2/feige-bootstrap/src/main/resources/application.yml`、`?? docker-v2/nginx/includes/csp-report-only.inc` 等（详见 `git status` 现场；本目录不复制全量清单以免与运行时漂移）。

## 6. 结论

- 10-18 第二轮审计给定的 17 个复验条目中：**12 项 A（修复+回归测试+既有实跑证据）**、**5 项 B（修复代码在，但缺回归测试或修复后实跑证据）**、**0 项 C（未找到修复）**。
- 不得据此宣称发布就绪：B 类 5 项（XFF、备份失败分支、前端三项）在发布材料里必须按"仅代码/证据不足"表述；XFF 的 defense 旧 jar 配置不一致（R2）应优先复核。
- 最需要下一轮动作的三件事：① 复核 XFF 运行态是否真的 `native`（R2/R3）；② 固化 HEAD 里的 k8s 幽灵键清理（R1）；③ 把前端三项与备份失败分支补一次实跑证据（R4/R5）。

## 7. Lead 追记（2026-10-20 09:07，本矩阵产出后）

1. **R2/R3（XFF）已核实并补测试**：`git show HEAD:...application.yml` 在 **HEAD 提交态就是
   `forward-headers-strategy: native`**（`git log -S` 指向配置清理线）；10-19 defense 旧 jar 打印 framework
   应为修复前构建，不构成回归。已新增 `XffTrustChainConfigTest`（2 tests）钉死 native + 4 个 nginx 入口
   覆写 `$remote_addr`/禁用 `$proxy_add_x_forwarded_for`，并在共享树 `mvn clean test` 实跑通过
   （`../20261020-shared-tree-verification/README.md`）。该行可从 B 上调为 **A-**（有防回退测试，仍缺端到端伪造请求测试）。
2. **R1（k8s TRUSTED_PROXY 幽灵键）**：HEAD `bf3f92fc` 两个 overlay 确实仍含该键；R-07 清理只存在于
   **未提交工作树**。本轮无法 git commit，台账按"工作树已清、HEAD 未固化"表述，提交时须一并带上。
3. **R4（前端三项）**：第四/五批 i18n 与既有 admin 修复的 vitest 实跑日志已由并行会话产生（mini 1442 tests、
   i18n 8 门禁），但尚未按"同一提交态 + 页面级 E2E"归档，保留 B 类。
4. **R5（备份失败分支）**：R-04 S3 成功链路已实测；**上传 sha 不匹配/中断等失败分支仍无回归测试**，保留 B 类。
5. **共享树单元面已补干净证据**：`mvn clean test` BUILD SUCCESS + `assert-surefire` EXIT=0
   （11 模块 / 393 报告 / 3206 tests / 0/0/0）；集成面沿用隔离副本 61 IT/284 tests 证据。
6. **R3/XFF 端到端已补（2026-10-20 09:13）**：`V2RateLimitE2EIT` 新增
   `spoofedForwardedForCannotEscapeTheBucket`——伪造 `X-Forwarded-For` 后仍 429（native 下不可信来源的
   XFF 被忽略）；同时实测限流运行态 429 + Retry-After + 桶落库。定向 IT **2/2 绿**
   （`../20261020-rate-limit-xff-runtime/README.md`，含 attempt1 的真实失败现场与测试台建模修正）。
   该行可从 B 上调为 **A**（配置形状 + 真进程伪造请求双层证据；nginx 边缘仍靠配置测试）。
7. **R4（前端三项）已补组件级运行证据（2026-10-20 09:12）**：admin 登录日志三态 4/4、策略页
   dirty+GET 5/5、SSE 401 4/4，mini 1442 tests、i18n 8 门禁（`../20261020-frontend-postfix/`）。
   可上调为 **A-**：组件/单元运行证据成立，仍缺浏览器 E2E 与真实后端联调。
8. **R5（备份失败分支）已闭环（2026-10-20 09:25）**：失败路径实测发现原脚本上传失败时
   exit=5 且不写 manifest（`set -e` 继承 rclone 退出码，跳过 exit-3 语义）；已修 `backup-v2.sh`：
   失败置 `UPLOAD_STATE=failed`→写 manifest→exit 3。复测三路径成功 exit 0/`ok`、失败 exit 3/`failed`、
   未配置 exit 3/`skipped`，失败轮不推 last_success；证据 `../20261020-r04-failure-path/`
   （含 `fix-verification/`）。该行上调为 **A**（sha mismatch 分支仍无单次注入，保留 A- 细项）。
