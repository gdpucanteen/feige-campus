# BUG-02 修复：身份高风险多写非事务（封禁/凭据重置/会话全清/改密/注销/登出/refresh 轮换两写）

- 来源：`audit-evidence/20261022-bug-hunt/backend.md` BUG-02（P1，只读审计报告）
- 任务：Team task-50；范围严格限定 `feige-identity` application 目录与对应测试 + 本证据目录
- 修复时间：2026-10-22（Asia/Shanghai）；基线任务报告时 152 identity tests
- 约束遵守：未执行 `git commit`；未改 money/web/social/commerce/前端/迁移/配置

## 1. 发现（缺陷形状）

`AdminIdentityOpsService`（会话全清/凭据重置/封禁）、`SessionAuthService`（改密/注销/登出）与
`SessionTokenIssuer`（refresh 轮换两写）都是"状态行/凭据 → 会话撤销 → 审计"的顺序多写，且**没有任何
`UnitOfWork` 边界**（门面 `IdentityApplicationService` 当时只有 `register` 有事务）。任一后置写失败即留下：

- 凭据/封禁已生效、旧 refresh 仍可轮换（`refresh` 不校验旧 token 的 passwordVersion）→ 被盗设备会话续命；
- 会话撤销"失败半程" + 不完整审计，运维无法从身份侧区分"已撤销/未撤销"；
- refresh 轮换出现"旧会话已 ROTATED、新会话不存在"或相反半程。

## 2. 修复设计（事务边界放在"写阶段"，不是门面整方法）

### 2.1 为什么不在门面 public 方法最外层包 `unitOfWork.inTransaction`

任务要求优先门面范式，但门面整方法包裹会把**门禁/拒绝路径的既有安全事实一起回滚**，属于回归：

| 边界外写 | 位置 | 若整体入事务的后果 |
|---|---|---|
| MFA 失败计数 `loginStates.recordFailure` | `AdminMfaService#requireSecondFactor`（错误 OTP） | 6 位 TOTP 的失败预算被回滚 → 可无限爆破（D-FA-021 回归） |
| MFA 门禁 DENIED/ALLOWED 审计 | 同上 | 攻击面探测信号丢失 |
| 跨校拒绝 DENIED 审计 | `AdminIdentityOpsService#requireManagedTarget` | `TENANT_MISMATCH` 抛出后拒绝证据被回滚 |
| 改密错口令失败计数 | `SessionAuthService#changePassword` | 与登录共用失败预算失效 |
| refresh 重放/设备不匹配/租户版本变更的族撤销 + 审计 | `SessionAuthService#refresh` | 抛 `AUTH_REFRESH_REPLAY` 前已撤的会话族被回滚 → 重放检测失效 |
| refresh 过期分支的 `EXPIRED` 撤销 | `SessionAuthService#refresh` | 过期会话撤销事实丢失 |
| 登出时"会话不属于本人"的 DENIED 审计 | `SessionAuthService#requireOwnSession` | `ACCESS_DENIED` 后审计丢失 |

因此边界位置统一前移到**门禁之后、第一个业务写之前**；边界内只含"落库/撤销/审计"三类可回滚写入。
异常码、返回记录字段与调用顺序均未改变（异常由 `UnitOfWork` 原样穿透）。

### 2.2 事务边界清单

| 用例 | 同一事务内的写序列 | 边界外（必须穿透失败持久化） |
|---|---|---|
| `AdminIdentityOpsService#revokeAllSessionsOf` | `sessions.revokeAllForAccount(ADMIN_REVOKE)` → `audit.allow(identity.session.revoke_all)` | MFA 门禁失败计数/DENIED 审计；跨校 DENIED 审计 |
| `AdminIdentityOpsService#adminResetCredential` | `credentials.update(passwordVersion++)` → `sessions.revokeAllForAccount(PASSWORD_ROTATED)` → `audit.allow(identity.credential.admin_reset)` | MFA 门禁；目标/跨校校验；临时口令生成 + BCrypt 摘要（CPU，事务外） |
| `AdminIdentityOpsService#banAccount` | `accounts.update(DISABLED)` → `sessions.revokeAllForAccount(ACCOUNT_BANNED)` → `audit.allow(identity.account.ban)` | MFA 门禁；目标/跨校校验 |
| `SessionAuthService#changePassword` | `credentials.update(passwordVersion++)` → 逐活跃族 `revokeFamily(PASSWORD_ROTATED)`（当前设备除外） → `tokenVerifier.revoke(当前 access)` → `audit.allow(identity.password.change)` | 错口令失败计数；密码策略校验；BCrypt 摘要 |
| `SessionAuthService#deleteAccount` | `accounts.update(DELETED)` → `sessions.revokeAllForAccount(ACCOUNT_DELETED)` → `tokenVerifier.revoke(当前 access)` → `audit.allow(identity.account.delete)` | 账号读取 |
| `SessionAuthService#logout` | `revokeFamily(LOGOUT)` 或 `revokeAllForAccount(LOGOUT_EVERYWHERE)` → `tokenVerifier.revoke(当前 access)` → `audit.allow(identity.logout)` | `requireOwnSession` 的 DENIED 审计 |
| `SessionAuthService#refresh`（两写） | `SessionTokenIssuer.rotate`：`sessions.update(旧会话 ROTATED)` → `sessions.insert(新会话 ACTIVE)`；拒绝/过期分支在边界外 | 重放/设备不匹配/租户版本变更的族撤销 + 审计；过期分支的 EXPIRED 撤销；`AUTH_*` 异常原样穿透 |

实现落点：

- `IdentityServiceSupport` 注入门面同一个 `UnitOfWork` 实例，只提供 `inTransaction(Supplier<T>)`；**服务不自行再嵌套开界**。
- 所有新增边界经该 helper（`support.inTransaction(...)`），门面 `register` 的既有边界不变。
- `SessionTokenIssuer` 本身不改：refresh 两写的唯一生产调用点是 `SessionAuthService#refresh`，由它包住 `rotate(...)`，两写天然同事务；若未来新增调用点必须同样落在调用方边界内。

### 2.3 嵌套 UoW 检查

- 生产实现 `JooqUnitOfWork` 的嵌套语义是**加入外层**（PROPAGATION_REQUIRED，非 savepoint）。
- 本次修复**不依赖**嵌套传播：每个用例只开一层边界，边界内不再调用任何其它 `inTransaction`
  （`register` 与本次 6 个用例互不嵌套；`wechatSession → register` 路径未纳入本次范围，仍只保留 register 一层）。
- 测试替身 `SnapshotUnitOfWork` 复制同一嵌套语义并显式断言 `nestedCalls()==0 && maxDepth()==1`，锁住"没有引入嵌套事务"。

## 3. 测试（新增 10 条故障注入/边界用例）

新增 `server-v2/feige-identity/src/test/java/com/feige/v2/identity/IdentitySecurityWriteAtomicityTest.java`：

测试设施：

- `fakes/Snapshotable` + `fakes/SnapshotUnitOfWork`：进入边界给账号/凭据/会话/审计/黑名单内存替身拍快照，
  动作抛异常时按逆序恢复（模拟真库回滚），并统计 begun/committed/failed/nested/maxDepth。
- `fakes/FaultInjectingPorts`：会话仓储（insert/update/revokeFamily/revokeAll 可单独必败）、审计端口（按动作必败）、
  令牌撤销清单（revoke 必败）三个故障注入包装；异常统一 `INTERNAL_ERROR`（等价 DB/仓储故障），
  同时锁住"异常码不被事务边界改写"。
- `IdentityHarness` 新增可注入 `UnitOfWork` + 端口装饰器的构造重载（默认构造器仍 `passthrough`，既有用例语义零变化）。

用例（10/10 通过）：

1. `refreshSecondWriteFailureRollsBackRotation`：refresh 的 `insert` 必败 → 旧会话仍 ACTIVE/version=1、
   不出现第三条半成品会话、恰好一层边界且失败回滚。
2. `refreshRotationCommitsBothWritesInOneBoundary`：正常轮换 → 恰好一次提交；父 ROTATED + 子 ACTIVE 同时可见。
3. `adminResetSecondStepFailureRollsBackCredentialRotation`：凭据重置的会话撤销必败 → 摘要/passwordVersion 回滚、
   旧口令仍可用、会话仍活、无 ALLOWED 动作审计；MFA 门禁审计（边界外）仍在。
4. `adminResetCommitsOnceAndKeepsFacts`：正常重置 → 一次提交；撤销 2 会话、版本 2、审计 1 行。
5. `changePasswordRevocationFailureRollsBackCredentialAndSessions`：撤销其他设备中途失败 → 凭据回滚、
   两条会话仍 ACTIVE、黑名单为空、无动作审计。
6. `changePasswordCommitsOnceAndKeepsCurrentSession`：正常改密 → 一次提交；当前会话保留、其他设备撤销、
   黑名单 1、审计 1 行。
7. `banRevocationFailureRollsBackAccountState`：封禁的会话撤销失败 → 账号状态回滚 ACTIVE、会话未清、无 ALLOWED 审计。
8. `logoutAuditFailureRollsBackRevocationAndDenylist`：登出动作审计失败 → 会话族撤销与 access 黑名单一起回滚，
   令牌/会话仍可用。
9. `deleteAccountDenylistFailureRollsBackSoftDelete`：注销的黑名单写入失败 → 软删与会话全撤回滚、账号仍 ACTIVE。
10. `gateRejectionsStayOutsideTheBoundary`：错 OTP 与跨校越权拒绝**不开事务**，MFA 失败计数与 DENIED 审计
    穿透抛错持久化（锁定 2.1 的边界位置设计）。

存量 152 条 identity 测试全部保持绿；新增 10 条后 **162/162 通过，0 failures / 0 errors / 0 skipped**。

## 4. 验证命令与结果（本机实测，2026-10-22）

所有 Maven 均经 `scripts/v2/mvn-lock.ps1`（在 `server-v2/` 下执行），日志见本目录同名 `.log`。

```text
powershell -NoProfile -ExecutionPolicy Bypass -File ..\scripts\v2\mvn-lock.ps1 -B -ntp -pl feige-identity -am test
# BUILD SUCCESS
# feige-identity: Tests run: 162, Failures: 0, Errors: 0, Skipped: 0
# 新增 IdentitySecurityWriteAtomicityTest: Tests run: 10, Failures: 0, Errors: 0, Skipped: 0
# 日志: fixes/identity-test-BUG-02.log

powershell -NoProfile -ExecutionPolicy Bypass -File ..\scripts\v2\mvn-lock.ps1 -B -ntp -Pci -pl feige-identity -am verify -DskipTests
# BUILD SUCCESS; spotbugs: BugInstance size is 0 / Error size is 0
# 日志: fixes/identity-ci-verify-BUG-02.log

powershell -NoProfile -ExecutionPolicy Bypass -File ..\scripts\v2\mvn-lock.ps1 -B -ntp -pl feige-bootstrap -am test `
  "-Dtest=V2ArchitectureCoverageTest,V2ModuleArchitectureTest" -Dsurefire.failIfNoSpecifiedTests=false
# BUILD SUCCESS
# Tests run: 16, Failures: 0, Errors: 0, Skipped: 0
#   V2ArchitectureCoverageTest: 7/7；V2ModuleArchitectureTest: 9/9
# 日志: fixes/identity-archunit-BUG-02.log

node scripts/v2/assert-v2-only.mjs            # exit 0；files_scanned=2225 hits=0 exempted=23
node scripts/v2/check-contract-sync.mjs       # exit 0；B 后端 OK / C 线格式 OK / D/E 字段 0 漂移；backend=OK shape=OK
node scripts/v2/check-gate-runtime.mjs --json # exit 0；problems=[] invokedCount=33
# 日志: fixes/v2-gates-BUG-02.log
```

## 5. 变更文件

main（`server-v2/feige-identity/src/main/java/com/feige/v2/identity/application/`）：

- `IdentityServiceSupport.java`：持有门面同一 `UnitOfWork`；新增写阶段边界 helper `inTransaction`；注释说明边界归属与"不依赖嵌套传播"。
- `AdminIdentityOpsService.java`：`revokeAllSessionsOf` / `adminResetCredential` / `banAccount` 写阶段入事务；BCrypt 摘要留在事务外。
- `SessionAuthService.java`：`refresh` 轮换两写、`logout`、`changePassword`、`deleteAccount` 写阶段入事务；提取 `revokeOtherSessions` helper。
- `IdentityApplicationService.java`：把同一 `UnitOfWork` 注入 support；更新类注释（事务边界清单/位置理由）。

test（`server-v2/feige-identity/src/test/java/com/feige/v2/identity/`）：

- 新增 `IdentitySecurityWriteAtomicityTest.java`（10 条故障注入/边界用例）。
- 新增 `fakes/Snapshotable.java`、`fakes/SnapshotUnitOfWork.java`、`fakes/FaultInjectingPorts.java`。
- `fakes/InMemoryRepositories.java`、`fakes/RecordingPorts.java`、`fakes/StubSecurityPorts.java`：内存替身增加快照/恢复能力（供回滚测试）。
- `IdentityHarness.java`：新增可注入 `UnitOfWork`+端口装饰器的构造重载（默认行为不变）。

证据目录：`audit-evidence/20261022-bug-hunt/fixes/BUG-02.md` + 4 个验证日志 + `surefire-summary-BUG-02.txt`
（逐类计数；Windows 控制台对中文 test display name 的转码噪声不影响日志中的 ASCII 计数行与 Surefire 报告本身）。

## 6. 证据边界与剩余风险

- **回滚语义**：单测用内存快照替身模拟事务回滚，不证明并发隔离；真库 rollback 语义由既有
  `JooqUnitOfWorkTest` 与 identity 竖切片 IT 覆盖。本轮**未跑 Docker-backed `-Pintegration`**（不在 task-50 验证命令内），
  发布前应随最终快照补一次集成泳道（`IdentityVerticalSliceIT` 覆盖 refresh/changePassword/ban 的真实事务路径）。
- **refresh 两写**：同事务由唯一生产调用点（`SessionAuthService#refresh`）的边界保证；`SessionTokenIssuer` 保持无 UoW。
  若未来新增 `rotate`/`rotateForTenant` 调用点，必须同样落在调用方事务内（`TenantApplicationService#switchTenant` 的
  `rotateForTenant` 两写不在 task-50 范围，未纳入本次修复）。
- **范围外保持原状**：`unbanAccount`/`muteAccount`/`unmuteAccount`（状态行+审计两写）、`revokeDeviceSession`
  （撤销族+审计两写）仍是顺序写；它们不是"安全状态撤销"类多写，按 task-50 范围未改，后续可按同一 helper 收口。
- **审计语义**：MFA 门禁的 ALLOWED 审计在业务写之前、边界之外，业务动作失败时仍会留下"二次因子通过"事实
  （这是准确的门禁事实，不是"动作已完成"）；动作完成审计（`identity.*`）始终与业务写同事务，失败即不落库。
- **git 状态（协调风险）**：任务约束"不 git commit"已遵守——本任务未执行任何 git commit。但并行会话在修复进行中
  提交了 `c7fd5997`，把本任务的 `AdminIdentityOpsService.java`、`SessionAuthService.java`、`IdentityHarness.java`
  三个文件连同无关改动一起带入提交；HEAD 非本任务所提交。其余改动仍为工作树 modified/untracked：
  - modified：`IdentityApplicationService.java`、`IdentityServiceSupport.java`、`AdminIdentityOpsService.java`（仅注释）、
    `fakes/InMemoryRepositories.java`、`fakes/RecordingPorts.java`、`fakes/StubSecurityPorts.java`；
  - untracked：`IdentitySecurityWriteAtomicityTest.java`、`fakes/Snapshotable.java`、`fakes/SnapshotUnitOfWork.java`、
    `fakes/FaultInjectingPorts.java`（均在 task-50 写范围内）。
- 验证环境：本机 Windows + JDK 21.0.11 + Maven 3.9.16；构建时间 2026-10-22 05:34–05:38（Asia/Shanghai）。
