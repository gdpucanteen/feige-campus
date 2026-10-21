# R-14 第五刀（收尾）：IdentityApplicationService 拆分（门面委托，行为不变）——2026-10-22

- 任务：task-40（R-14 上帝类拆分第五刀、当前唯一剩余上帝类；承接前四刀：Trade 读/写、Errand 五簇、管理端 Controller）
- 对基：HEAD `33e6eeeb`（2026-10-22 04:22:45，前四刀已提交）；本刀**未 git commit**，仅本地工作树改动
- 范围：只碰 `server-v2/feige-identity/src/main/java/com/feige/v2/identity/application/` 与证据目录/决策文档
- 结论：**结构拆分完成、行为不变**；identity 单测基线/改后均 **152 / 0 / 0 / 0**，CI/ArchUnit/V2 门禁全绿。

## 1. 拆分结果（4 个同包新类 + 门面）

| 新类/门面 | 行数 | 职责 |
|---|---|---|
| `IdentityApplicationService`（**门面**） | **461**（原 1175，**−60.8%**） | 全部 public API/records/构造器/7 个后置注入 setter；门面委托；**唯一事务边界** `register` 的 `unitOfWork.inTransaction` |
| `IdentityServiceSupport`（新） | 175 | 16 个构造器依赖 + 7 个 volatile 后置注入通道/策略源 + 共享辅助（`currentLockPolicy` / `tokenExpiryOf` / `requireAcceptablePassword` / `SecureRandom`）；不持有 `UnitOfWork` |
| `SessionAuthService`（新） | 544 | 口令登录、微信无感登陆（含 openid 免密签发、手机号认领/注册）、refresh 轮换、登出、设备会话列表/详情/吊销、自助改密、注销 |
| `RegistrationService`（新） | 71 | 自注册三步写（account→credential→membership）+ 幂等记录 + 审计的 **工作单元内方法体**；幂等重放判定 |
| `AdminIdentityOpsService`（新） | 248 | 管理端会话全清、凭据重置（一次性临时密码）、封禁/解封、禁言/解禁、账号详情、`requireManagedTarget` 权限/跨校判定 |

**同包而非子包**：公开 record/enum 全部留在门面（避免公开 API 全限定名迁移）；新服务需访问门面包内
record（`RegisterCommand`/`LoginCommand`/`DeviceSessionView` 等）与共享辅助，同包可保持包私有访问、
不新增 public 面。新服务均为**包内可见、非 Spring Bean**，由门面构造器内装配，避免代理语义变化。

## 2. 公开 API / 边界零变化（逐项核对）

| 核对项 | 结果 |
|---|---|
| public 声明（方法/构造器/record 组件）HEAD vs 当前门面 | **47 = 47，零差异**（含 4 个 record 的紧凑构造器、`LoginCommand` 兼容构造器） |
| 构造器签名 | 17 参逐字保留（顺序/类型不变）；内部装配 4 个协作者 |
| 7 个后置注入 setter（微信渠道/登录审计/安全告警/告警开关/锁定策略源/密码长度源/metrics） | 全部保留在门面，转发 `IdentityServiceSupport`；校验消息与默认值不变 |
| 事务边界 | 原实现唯一 `unitOfWork.inTransaction` 在 `register`；**仍在门面 `register` 上**，新类不持有 `UnitOfWork`（grep 仅 javadoc 提及） |
| 审计/告警/锁定/异常码 | 方法体逐行迁移；`AuditTrailPort`、`SecurityAlertPort`、`LoginAuditPort`、`LoginLockPolicySource` 调用顺序与旁路吞异常纪律未改；`ErrorCode` 与文案逐字未改 |
| Controller/worker/IT 调用点 | 零改动（构造器/签名/setter 不变；新类包内可见） |
| `@Transactional` | 原类与拆分后均 **0 个** `@Transactional`（本仓用显式 `UnitOfWork`）；无事务注解迁移问题 |

## 3. 测试前后（`mvn -B -ntp -pl feige-identity -am test`，经 mvn-lock）

| 模块 | 基线（改前） | 改后 | 差异 |
|---|---|---|---|
| feige-kernel | 21 / 0 / 0 / 0 | 21 / 0 / 0 / 0 | — |
| feige-contracts | 7 / 0 / 0 / 0 | 7 / 0 / 0 / 0 | — |
| feige-identity | **152 / 0 / 0 / 0** | **152 / 0 / 0 / 0** | 0（纯结构迁移，无测试新增/删除） |

覆盖身份域关键回归面（登录锁定持久化/注册原子性/微信无感登录/设备会话/管理端凭据重置/登录审计 PII 等）
全部继续绿。

## 4. 命令与退出码（日志见本目录，均经 `scripts/v2/mvn-lock.ps1`）

| # | 命令（workdir=`server-v2`） | 退出码 | 耗时 | 日志 |
|---|---|---|---|---|
| 1 | `mvn -B -ntp -pl feige-identity -am test`（**基线**） | **0** | 9.4s | `baseline-mvn-test.log` |
| 2 | `mvn -B -ntp -pl feige-identity -am test`（改后） | **0** | 12.6s | `post-mvn-test.log` |
| 3 | `mvn -B -ntp -Pci -pl feige-identity -am verify -DskipTests` | **0** | 19.3s | `post-mvn-ci-verify.log` |
| 4 | `mvn -B -ntp --offline -pl feige-bootstrap -am test`（ArchUnit 定向：`-Dtest=V2ArchitectureCoverageTest,V2ModuleArchitectureTest` 经 `MAVEN_ARGS`） | **0** | 20.2s | `archunit-test.log` |
| 5 | `node scripts/v2/assert-v2-only.mjs` | **0** | — | `v2-gates.log` |
| 6 | `node scripts/v2/check-contract-sync.mjs` | **0** | — | `v2-gates.log` |
| 7 | `node scripts/v2/check-gate-runtime.mjs --json` | **0** | — | `v2-gates.log` |

- 命令 4 结果：`V2ArchitectureCoverageTest` **7/7** + `V2ModuleArchitectureTest` **9/9**（16/16），
  该命令从源码**编译全部 12 个 reactor 模块**（main+test 源码），证明 web/bootstrap/IT 调用点零改可编译、
  ArchUnit 不新增违规。
- 命令 3 结果：`-Pci` spotbugs check 在 kernel/contracts/identity 全部通过，BUILD SUCCESS。
- 过程说明：ArchUnit 首次尝试把工作目录误设为仓库根（`-pl feige-bootstrap` 报 "Could not find the selected
  project in the reactor"），与代码无关；修正 workdir 后 EXIT=0，最终日志为修正后结果。
- 门禁读数：三项 V2 门禁均 EXIT=0（详见日志）。

## 5. 规模与等价性

| 文件 | 前 | 后 |
|---|---|---|
| `IdentityApplicationService.java` | 1175 | **461**（−714 行，−60.8%） |
| `IdentityServiceSupport.java` | 0 | 175 |
| `RegistrationService.java` | 0 | 71 |
| `SessionAuthService.java` | 0 | 544 |
| `AdminIdentityOpsService.java` | 0 | 248 |
| 合计 | 1175 | 1499（+324：类头/Javadoc/包内可见性/拆分 import；无逻辑新增） |

方法体逐行迁移；仅 `private` → 包内可见（供门面委托/簇间共享）；唯一的"接线"变化是
`wechatSession` 中新客注册经门面注入的 `this::register` 回调走原事务边界（语义不变）。

## 6. 边界与残余风险

- **未 git commit**：改动仅本地工作树（门面 M + 4 个新文件 + 本目录 + 决策文档）。
- **`-Pintegration` 真库 IT 未重跑**：本刀无写路径/事务语义改动，但按 `P2-STRUCTURAL-DECISIONS`
  验收门 2，发布前仍需一次与最终快照同源的集成泳道证据；Bootstrap 装配上下文未单独启动
  （ArchUnit 命令已编译全部 12 模块 main+test 源码）。
- **未做逐簇中间回归**：一次完成四簇迁移后跑全量 identity 单测（152 绿）；若要求严格逐簇证据，
  可在干净窗口逐簇回放（本刀未做，如实登记）。
- **新服务非 Spring Bean、调用方仍走门面**：与 Trade/Errand 前几刀同口径；后续若要"门面去依赖 + 提 Bean"，
  属规范化后续项（不影响公开 API）。
- **record/公开模型仍留门面**：全限定名不变；如需独立到更多文件，属单独"API 迁移窗口"。

## 7. R-14 结案建议（供 lead/台账决策）

- **已完成**：决策文档 §R-14 表格中的 4 个上帝类均完成"门面委托式"拆分（Trade 读/写两刀 + Errand 五簇 +
  V2AdminErrandController 子域 + 本刀 Identity），公开 API/调用点/事务边界零改，每刀均有模块单测 + CI +
  ArchUnit + V2 门禁证据。
- **建议状态**：R-14 可标记为"**结构性拆分完成（门面委托范式），剩余规范化项另行排期**"——剩余为
  ① 新服务提 Spring Bean 并逐步迁移调用方；② record/公开模型迁移窗口；③ 与最终快照同源的
  `-Pintegration` 真库 IT 一次；④ 可选：逐簇/逐刀回放。**不建议**在未补集成证据前把 R-14 描述为
  "全部验证完成"。
- **证据索引**：本目录（Identity 刀）+ 各前刀目录（`20261022-r14-trade-read-split/`、
  `20261022-r14-trade-write-split/`、`20261022-r14-errand-split/`、`20261022-r14-admin-errand-controller-split/`）。
